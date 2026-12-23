package io.workflowgod.server.cases;

import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.diff.Migration;
import io.workflowgod.core.engine.CaseFlow;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.ChildLink;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.ResolvedForm;
import io.workflowgod.core.form.Values;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.FieldDef;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.core.model.WorkflowDef;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.app.AppSettings;
import io.workflowgod.server.auth.Away;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.files.UploadPolicy;
import io.workflowgod.server.notify.NotificationService;
import io.workflowgod.server.notify.Webhooks;
import io.workflowgod.server.setup.Welcome;
import io.workflowgod.server.setup.Workspace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;


/**
 * Loads a case, lets the engine change it, and saves the result and its history in one
 * transaction. Parents and child cases move together through {@link CaseFlow}; notifications for
 * whatever changed are written in the same transaction.
 */
@Service
public class CaseService {

    private final AppRegistry apps;
    private final CaseRepository repo;
    private final WgProperties props;
    private final Directory directory;
    private final NotificationService notices;

    private final UploadPolicy uploads;
    private final Away away;
    private final Webhooks webhooks;
    private final TransactionTemplate tx;
    @Autowired
    private AppSettings appSettings;
    @Autowired
    private Workspace workspace;
    @Autowired
    private Welcome welcome;
    private static final User SYSTEM = new User("system", "System", Set.of());

    public CaseService(AppRegistry apps, CaseRepository repo, WgProperties props, Directory directory, NotificationService notices,
                       UploadPolicy uploads, Away away,
                       Webhooks webhooks, TransactionTemplate tx) {
        this.tx = tx;
        this.webhooks = webhooks;
        this.uploads = uploads;
        this.away = away;
        this.apps = apps;
        this.repo = repo;
        this.props = props;
        this.directory = directory;
        this.notices = notices;
    }

    // ---------------------------------------------------------------- people and apps

    /** An active person from the directory, for callers that only have an id (MCP tokens). */
    public User user(String id) {
        return directory.find(id).filter(Directory.Person::active).map(Directory.Person::asUser)
                .orElseThrow(() -> new EngineException(EngineException.Kind.NOT_ALLOWED, "There is no active person '" + id + "'"));
    }

    public Views.Me me(Directory.Person p) {
        User u = p.asUser();
        List<Views.AppRef> refs = appRefs(u);
        return new Views.Me(p.id(), p.name(), p.email(), List.copyOf(p.groups()), u.admin(), refs.stream().anyMatch(Views.AppRef::canStart),
                p.role().name(), p.mustChangePassword(), p.emailNotifications(), p.test(), refs, awayView(p.id()), workspace.name(), welcome.seen(p.id()),
                workspace.currency());
    }

    public List<Views.AppRef> appRefs(User u) {
        Map<String, AppSettings.Settings> all = appSettings.all();
        return apps.slots().stream().map(s -> {
            List<String> starters = s.current().app().whoCanStart();
            var st = all.getOrDefault(s.key(), AppSettings.Settings.NONE);
            return new Views.AppRef(s.key(), s.current().app().name(), s.current().app().description(),
                    st.startable() && (starters.isEmpty() || u.inAny(starters)), st.category(), st.paused(), st.retired());
        }).toList();
    }

    public Views.AppInfoView appInfo(String key) {
        AppRegistry.Slot slot = key == null || key.isBlank() ? apps.first() : apps.slot(key);
        AppDefinition a = slot.current();
        List<Views.TaskInfo> tasks = a.tasksInOrder().values().stream()
                .map(t -> new Views.TaskInfo(t.key(), t.number(), t.title(), t.assigneeLabel())).toList();
        return new Views.AppInfoView(slot.key(), a.app().name(), a.app().description(), slot.version(), a.contentHash(), tasks);
    }

    private String appName(String key) {
        return apps.has(key) ? apps.slot(key).current().app().name() : key;
    }

    // ---------------------------------------------------------------- storage for CaseFlow

    /** Gives CaseFlow cases from the database, remembering each one's lock version for saving. */
    private final class Store implements CaseFlow.Store {
        final Map<String, Integer> locks = new HashMap<>();

        @Override
        public Engine engine(CaseState s) {
            return apps.engine(s.appKey, s.appVersion);
        }

        @Override
        public CaseState load(String caseId) {
            return repo.find(UUID.fromString(caseId)).map(l -> {
                locks.put(caseId, l.lockVersion());
                return l.state();
            }).orElse(null);
        }

        CaseState loadOrFail(UUID caseId) {
            CaseState s = load(caseId.toString());
            if (s == null) {
                throw notFound("There is no such case");
            }
            return s;
        }

        @Override
        public String newId() {
            return UUID.randomUUID().toString();
        }

        @Override
        public long nextNumber() {
            return repo.nextCaseNumber();
        }

        void settle(CaseState s, Outcome out, boolean created, User actor) {
            List<CaseFlow.Touched> touched = CaseFlow.settle(this, s, out, created);
            redirectForAway(touched);
            for (CaseFlow.Touched t : touched) {
                if (t.created()) {
                    repo.insert(t.state(), t.outcome());
                } else {
                    repo.update(t.state(), locks.get(t.state().id), t.outcome());
                }
            }
            notices.afterChange(touched, actor);
            webhooks.afterChange(touched, actor);
        }
    }

    // ---------------------------------------------------------------- actions

    @Transactional
    public UUID start(User user, String appKey) {
        String key = appKey;
        if (key == null || key.isBlank()) {
            List<Views.AppRef> startable = appRefs(user).stream().filter(Views.AppRef::canStart).toList();
            if (startable.size() != 1) {
                throw new EngineException(EngineException.Kind.INVALID, startable.isEmpty() ? "You can't start a case in any app"
                        : "Say which app to start a case in: " + String.join(", ", startable.stream().map(Views.AppRef::key).toList()));
            }
            key = startable.get(0).key();
        }
        AppRegistry.Slot slot = apps.slot(key);
        var settings = appSettings.get(key);
        if (settings.retired()) {
            throw new EngineException(EngineException.Kind.CONFLICT, slot.current().app().name() + " has been retired, so new cases can't be started. Ask an admin");
        }
        if (settings.paused()) {
            throw new EngineException(EngineException.Kind.CONFLICT, "New cases of " + slot.current().app().name() + " are paused for now. Ask an admin");
        }
        Store store = new Store();
        Outcome out = Outcome.empty();
        UUID id = UUID.randomUUID();
        CaseState s = apps.engine(key, slot.version()).start(id.toString(), repo.nextCaseNumber(), slot.version(), user, out);
        store.settle(s, out, true, user);
        return id;
    }

    @Transactional
    public UUID submit(String runId, Map<String, Object> answers, User user) {
        return onRun(runId, user, (engine, s) -> {
            checkFiles(engine, s, runId, answers);
            Outcome out = Outcome.empty();
            engine.submit(s, runId, answers, user, out);
            return out;
        });
    }

    @Transactional
    public UUID sendBack(String runId, String to, String comment, User user) {
        return onRun(runId, user, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.sendBack(s, runId, to, comment, user, out);
            return out;
        });
    }

    @Transactional
    public UUID reject(String runId, String reason, User user) {
        return onRun(runId, user, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.reject(s, runId, reason, user, out);
            return out;
        });
    }

    @Transactional
    public UUID edit(String runId, Map<String, Object> answers, String reason, User user) {
        return onRun(runId, user, (engine, s) -> {
            checkFiles(engine, s, runId, answers);
            Outcome out = Outcome.empty();
            engine.edit(s, runId, answers, reason, user, out);
            return out;
        });
    }

    @Transactional
    public UUID claim(String runId, User user) {
        return onRun(runId, user, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.claim(s, runId, user, out);
            return out;
        });
    }

    @Transactional
    public UUID release(String runId, User user) {
        return onRun(runId, user, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.release(s, runId, user, out);
            return out;
        });
    }

    /** What became of a switched-off person's open tasks. */
    public record HandBack(int backInQueue, int stillWithThem) {
    }

    /**
     * When someone is switched off, team tasks they had taken go back to their team's queue, so nobody waits
     * on a person who can't sign in. Tasks given to them by name are counted, for an admin to hand on.
     */
    public HandBack handBackFrom(String userId, User admin) {
        return handBackFrom(userId, null, admin);
    }

    /** The same, only for tasks of the given teams (null for every team): for someone taken out of a team. */
    public HandBack handBackFrom(String userId, Set<String> teams, User admin) {
        int back = 0;
        for (String runId : repo.openTakenBy(userId, teams)) {
            try {
                release(runId, admin);
                back++;
            } catch (EngineException e) {
                // Finished or put back meanwhile: nothing to do.
            }
        }
        return new HandBack(back, repo.openAssignedTo(userId));
    }

    @Transactional
    public UUID assign(String runId, String toUserId, String note, User admin) {
        User to = directory.find(toUserId).filter(Directory.Person::active).map(Directory.Person::asUser)
                .orElseThrow(() -> new EngineException(EngineException.Kind.INVALID, "There is no active person '" + toUserId + "'"));
        UUID caseId = onRun(runId, admin, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.assign(s, runId, to, admin, note, out);
            return out;
        });
        directory.log(admin.id(), "task.assigned", to.id(), "run " + runId);
        return caseId;
    }

    @Transactional
    public void reopen(UUID caseId, String step, Engine.ReopenMode mode, boolean keepAnswers, String reason, User user) {
        Store store = new Store();
        CaseState s = store.loadOrFail(caseId);
        Outcome out = Outcome.empty();
        apps.engine(s.appKey, s.appVersion).reopen(s, step, mode, keepAnswers, reason, user, out);
        store.settle(s, out, false, user);
        directory.log(user.id(), "case.reopened", s.appKey, "#" + s.number + " from " + step + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()));
    }

    public List<Views.StepView> reopenPreview(UUID caseId, String step, Engine.ReopenMode mode, User user) {
        CaseState s = load(caseId);
        Engine engine = apps.engine(s.appKey, s.appVersion);
        if (!engine.isAdmin(user)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can reopen");
        }
        return engine.reopenPreview(s, step, mode).stream().map(k -> step(engine, s, k)).toList();
    }

    private interface Action {
        Outcome apply(Engine engine, CaseState s);
    }

    private UUID onRun(String runId, User user, Action action) {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        Store store = new Store();
        CaseState s = store.loadOrFail(caseId);
        Outcome out = action.apply(apps.engine(s.appKey, s.appVersion), s);
        store.settle(s, out, false, user);
        return caseId;
    }

    /** Answers may only point at files uploaded to this case. */
    private void checkFiles(Engine engine, CaseState s, String runId, Map<String, Object> answers) {
        if (answers == null || answers.isEmpty()) {
            return;
        }
        Set<UUID> own = null;
        for (Map.Entry<String, Object> e : answers.entrySet()) {
            FieldDef f = engine.app().field(e.getKey());
            if (f == null) {
                continue;
            }
            List<String> ids = new ArrayList<>();
            collectFileIds(engine.app(), f, e.getValue(), ids);
            for (String id : ids) {
                if (own == null) {
                    own = repo.fileIdsOfCase(UUID.fromString(s.id));
                }
                UUID u;
                try {
                    u = UUID.fromString(id);
                } catch (IllegalArgumentException ex) {
                    throw new EngineException(EngineException.Kind.INVALID, f.label() + " refers to a file that wasn't uploaded here", Map.of(f.key(), "Unknown file"));
                }
                if (!own.contains(u)) {
                    throw new EngineException(EngineException.Kind.INVALID, f.label() + " refers to a file that wasn't uploaded to this case", Map.of(f.key(), "Unknown file"));
                }
            }
        }
    }

    private static void collectFileIds(AppDefinition app, FieldDef f, Object v, List<String> out) {
        if ("file".equals(f.type()) && v instanceof List<?> files) {
            for (Object o : files) {
                if (o instanceof Map<?, ?> m && m.get("id") != null) {
                    out.add(m.get("id").toString());
                } else if (o instanceof String id) {
                    out.add(id);
                }
            }
        } else if (f.isTable() && v instanceof List<?> rows) {
            for (Object r : rows) {
                if (r instanceof Map<?, ?> row) {
                    for (String c : f.allColumns()) {
                        FieldDef col = app.field(c);
                        if (col != null && "file".equals(col.type())) {
                            collectFileIds(app, col, row.get(c), out);
                        }
                    }
                }
            }
        }
    }

    /**
     * Stores an uploaded file. With {@code field}, the file is for a file field (or a file column of
     * a table) on the task's form, and the caller puts the returned id in the answers. Without it, it
     * is a task attachment.
     */
    @Transactional
    public Views.FileView attach(String runId, MultipartFile file, String field, User user) throws IOException {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        Store store = new Store();
        CaseState s = store.loadOrFail(caseId);
        Engine engine = apps.engine(s.appKey, s.appVersion);
        UUID fileId = UUID.randomUUID();
        UploadPolicy.Accepted accepted;
        try (InputStream in = file.getInputStream()) {
            accepted = uploads.check(file.getOriginalFilename(), file.getSize(), in);
        }
        String name = accepted.name();
        Outcome out = Outcome.empty();
        if (field == null || field.isBlank()) {
            engine.attach(s, runId, fileId.toString(), name, user, out);
        } else {
            TaskRun run = s.run(runId).orElseThrow(() -> notFound("There is no task run " + runId));
            if (run.status != TaskRun.Status.OPEN || !engine.canWork(user, run)) {
                throw new EngineException(EngineException.Kind.NOT_ALLOWED, "You can't add files to this task");
            }
            ResolvedForm form = engine.form(s, run, user, null);
            boolean ok = form.allFields().stream().anyMatch(f -> f.editable() && f.key().equals(field)
                    && ("file".equals(f.type()) || f.columns().stream().anyMatch(c -> "file".equals(c.type()))));
            if (!ok) {
                throw new EngineException(EngineException.Kind.INVALID, "This form has no file question called '" + field + "'");
            }
        }
        Path dir = props.filePath().resolve(caseId.toString());
        Files.createDirectories(dir);
        Path target = dir.resolve(fileId.toString());
        file.transferTo(target.toAbsolutePath());
        repo.insertFile(new CaseRepository.StoredFile(fileId, caseId, runId, name, accepted.contentType(), file.getSize(),
                props.filePath().relativize(target).toString(), user.id()));
        if (!out.events().isEmpty()) {
            store.settle(s, out, false, user);
        }
        return new Views.FileView(fileId, name, file.getSize(), runId);
    }

    public record FileDownload(String name, String contentType, Path path) {
    }

    public FileDownload download(UUID fileId, User user) {
        CaseRepository.StoredFile f = repo.file(fileId).orElseThrow(() -> notFound("There is no such file"));
        checkCanSee(f.caseId(), user);
        return new FileDownload(f.name(), f.contentType(), props.filePath().resolve(f.storagePath()));
    }

    private CaseState load(UUID caseId) {
        return repo.find(caseId).map(CaseRepository.Loaded::state).orElseThrow(() -> notFound("There is no such case"));
    }

    // ---------------------------------------------------------------- out of office

    public Views.AwayView awayView(String userId) {
        LocalDate today = LocalDate.now(props.zone());
        return away.currentOrNext(userId, today).map(p -> new Views.AwayView(p.startsOn(), p.endsOn(), p.delegateId(),
                directory.name(p.delegateId()), p.note(), p.covers(today))).orElse(null);
    }

    /** Sets someone's out-of-office period. {@code by} is the person themselves or an admin. */
    @Transactional
    public Views.AwayView setAway(String userId, String delegateId, LocalDate from, LocalDate to, String note, User by) {
        LocalDate today = LocalDate.now(props.zone());
        if (from == null || to == null) {
            throw new EngineException(EngineException.Kind.INVALID, "Say from and to which day you are away");
        }
        if (to.isBefore(from)) {
            throw new EngineException(EngineException.Kind.INVALID, "The last day can't be before the first", Map.of("endsOn", "Before the first day"));
        }
        if (to.isBefore(today)) {
            throw new EngineException(EngineException.Kind.INVALID, "Those days are already over", Map.of("endsOn", "In the past"));
        }
        if (to.isAfter(from.plusDays(366))) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep it to a year at most", Map.of("endsOn", "Too far"));
        }
        if (delegateId == null || delegateId.equals(userId)) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick someone else to look after the tasks", Map.of("delegate", "Pick someone"));
        }
        Directory.Person delegate = directory.find(delegateId).filter(Directory.Person::active)
                .orElseThrow(() -> new EngineException(EngineException.Kind.INVALID, "There is no active person '" + delegateId + "'", Map.of("delegate", "Unknown")));
        String cleanNote = note == null || note.isBlank() ? null : note.strip().substring(0, Math.min(note.strip().length(), 300));
        Away.Period p = away.set(userId, delegate.id(), from, to, cleanNote, by.id(), today);
        directory.log(by.id(), "user.away", userId, from + " to " + to + ", tasks to " + delegate.name());
        if (p.covers(today)) {
            handOverForAway(p);
        }
        return awayView(userId);
    }

    @Transactional
    public void cancelAway(String userId, User by) {
        if (away.cancel(userId, LocalDate.now(props.zone()))) {
            directory.log(by.id(), "user.back", userId, null);
        }
    }

    /** Active people whose name or id matches, for picking who covers. Only names and ids. */
    public List<Views.PersonRef> findPeople(String q) {
        if (q == null || q.strip().length() < 2) {
            return List.of();
        }
        return directory.search(q.strip(), null, null, true, null, 0, 8).people().stream()
                .map(p -> new Views.PersonRef(p.id(), p.name())).toList();
    }

    /** Who should get a task meant for this person today: the person themselves, or whoever covers for them. */
    private Optional<Directory.Person> coverFor(String userId) {
        LocalDate today = LocalDate.now(props.zone());
        String current = userId;
        Set<String> seen = new HashSet<>();
        Directory.Person cover = null;
        while (current != null && seen.add(current) && seen.size() <= 5) {
            Optional<Away.Period> p = away.on(current, today);
            if (p.isEmpty()) {
                break;
            }
            Directory.Person next = directory.find(p.get().delegateId()).filter(Directory.Person::active).orElse(null);
            if (next == null) {
                break;
            }
            cover = next;
            current = next.id();
        }
        return Optional.ofNullable(cover).filter(c -> !c.id().equals(userId));
    }

    /** Tasks that just opened for someone who is away go straight to the person covering for them. */
    private void redirectForAway(List<CaseFlow.Touched> touched) {
        for (CaseFlow.Touched t : touched) {
            Set<String> opened = new HashSet<>();
            t.outcome().events().stream().filter(e -> "task.opened".equals(e.type()) && e.runId() != null).forEach(e -> opened.add(e.runId()));
            for (TaskRun r : List.copyOf(t.state().runs)) {
                String with = r.claimedBy != null ? r.claimedBy : r.assignedUser;
                if (r.status != TaskRun.Status.OPEN || with == null || !opened.contains(r.id)) {
                    continue;
                }
                coverFor(with).ifPresent(c -> apps.engine(t.state().appKey, t.state().appVersion)
                        .handOver(t.state(), r.id, c.id(), c.name(), directory.name(with) + " is away", true, t.outcome()));
            }
        }
    }

    /** Hands every open task that is with someone who has gone away to the person covering for them. */
    @Transactional
    public int handOverForAway(Away.Period p) {
        Directory.Person cover = coverFor(p.userId()).orElse(null);
        int moved = 0;
        if (cover != null) {
            Map<String, List<String>> byCase = new LinkedHashMap<>();
            for (String[] row : away.openRunsWith(p.userId())) {
                byCase.computeIfAbsent(row[1], k -> new ArrayList<>()).add(row[0]);
            }
            String why = directory.name(p.userId()) + " is away until " + p.endsOn();
            for (var e : byCase.entrySet()) {
                Store store = new Store();
                CaseState s = store.load(e.getKey());
                if (s == null || s.status != CaseState.Status.ACTIVE) {
                    continue;
                }
                Outcome out = Outcome.empty();
                for (String runId : e.getValue()) {
                    apps.engine(s.appKey, s.appVersion).handOver(s, runId, cover.id(), cover.name(), why, false, out);
                    moved++;
                }
                store.settle(s, out, false, SYSTEM);
            }
        }
        away.markApplied(p.id());
        return moved;
    }

    // ---------------------------------------------------------------- escalation

    /**
     * Escalates every open task that stayed overdue past its escalation time. Each task is saved in its
     * own transaction, so one that can't be escalated (its app was removed, say) doesn't hold up the rest.
     */
    public int escalateDue() {
        int n = 0;
        for (String runId : repo.escalationsDue(100)) {
            try {
                Boolean did = tx.execute(t -> {
                    boolean[] d = {false};
                    onRun(runId, SYSTEM, (engine, s) -> {
                        Outcome out = Outcome.empty();
                        d[0] = engine.escalate(s, runId, out);
                        return out;
                    });
                    return d[0];
                });
                if (Boolean.TRUE.equals(did)) {
                    n++;
                }
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(CaseService.class).warn("Could not escalate task {}; trying again in an hour: {}", runId, e.getMessage());
                repo.postponeEscalation(runId);
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- open work (admins)

    /** The most tasks one bulk action may change, so a slip of the mouse can't touch thousands. */
    public static final int BULK_LIMIT = 200;

    public Views.WorkPageView openWork(User admin, CaseRepository.WorkFilter f, int offset, int limit) {
        requireAdmin(admin, "see all open work");
        Instant now = Instant.now();
        List<Views.WorkItemView> items = repo.openWork(f, offset, limit).stream().map(i -> {
            TaskDef t = apps.engine(i.appKey(), i.appVersion()).app().task(i.taskKey());
            String holderId = i.claimedBy() != null ? i.claimedBy() : i.assignedUser();
            return new Views.WorkItemView(i.runId(), i.caseId(), i.caseNumber(), i.caseTitle(), i.appKey(), appName(i.appKey()), i.taskKey(),
                    t == null ? i.taskKey() : t.title(), t == null ? null : t.number(), i.assignedGroup(), holderId, name(holderId),
                    i.openedAt(), i.dueAt(), i.dueAt() != null && i.dueAt().isBefore(now), i.parentId() != null);
        }).toList();
        return new Views.WorkPageView(items, repo.countOpenWork(f));
    }

    /**
     * Gives many open tasks to one person, or puts them back in their team's queue ({@code toUserId}
     * null). A task that closed or moved meanwhile is skipped with a reason, and the others still change.
     */
    @Transactional
    public Views.BulkResultView bulkReassign(List<String> runIds, String toUserId, String note, User admin) {
        requireAdmin(admin, "reassign tasks");
        List<String> ids = runIds == null ? List.of() : runIds.stream().filter(Objects::nonNull).map(String::strip).distinct().toList();
        if (ids.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick at least one task");
        }
        if (ids.size() > BULK_LIMIT) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick at most " + BULK_LIMIT + " tasks at a time");
        }
        User to = toUserId == null || toUserId.isBlank() ? null : directory.find(toUserId.strip()).filter(Directory.Person::active)
                .map(Directory.Person::asUser)
                .orElseThrow(() -> new EngineException(EngineException.Kind.INVALID, "There is no active person '" + toUserId + "'"));
        List<Views.SkippedView> skipped = new ArrayList<>();
        Map<UUID, List<String>> byCase = new LinkedHashMap<>();
        for (String id : ids) {
            repo.caseIdForRun(id).ifPresentOrElse(c -> byCase.computeIfAbsent(c, k -> new ArrayList<>()).add(id),
                    () -> skipped.add(new Views.SkippedView(id, "There is no such task")));
        }
        int done = 0;
        for (var e : byCase.entrySet()) {
            Store store = new Store();
            CaseState s = store.load(e.getKey().toString());
            if (s == null || s.status != CaseState.Status.ACTIVE) {
                e.getValue().forEach(id -> skipped.add(new Views.SkippedView(id, "The case is no longer running")));
                continue;
            }
            Engine engine = apps.engine(s.appKey, s.appVersion);
            Outcome out = Outcome.empty();
            int changedHere = 0;
            for (String id : e.getValue()) {
                TaskRun run = s.run(id).orElse(null);
                String why = run == null ? "There is no such task"
                        : run.status != TaskRun.Status.OPEN ? "The task is no longer open"
                        : to != null && to.id().equals(run.claimedBy) ? "The task is already with " + to.name()
                        : to == null && run.claimedBy == null ? "Nobody has taken the task"
                        : to == null && run.assignedGroup == null ? "The task has no team queue to go back to"
                        : null;
                if (why != null) {
                    skipped.add(new Views.SkippedView(id, why));
                    continue;
                }
                if (to != null) {
                    engine.assign(s, id, to, admin, note, out);
                } else {
                    engine.release(s, id, admin, out);
                }
                changedHere++;
            }
            if (changedHere > 0) {
                store.settle(s, out, false, admin);
                done += changedHere;
            }
        }
        if (done > 0) {
            directory.log(admin.id(), to != null ? "tasks.reassigned" : "tasks.released", to != null ? to.id() : null,
                    done + (done == 1 ? " task" : " tasks") + (to != null ? " given to " + to.name() : " put back in team queues")
                            + (note == null || note.isBlank() ? "" : ": " + note.strip()));
        }
        return new Views.BulkResultView(done, skipped);
    }

    private static void requireAdmin(User user, String what) {
        if (!user.admin()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can " + what);
        }
    }

    // ---------------------------------------------------------------- moving to a new version

    private CaseState rootOf(Store store, CaseState s) {
        CaseState c = s;
        while (c.parentId != null) {
            CaseState p = store.load(c.parentId);
            if (p == null) {
                break;
            }
            c = p;
        }
        return c;
    }

    /** A case and every sub-case under it: they always follow the same version, so they move together. */
    private List<CaseState> family(Store store, CaseState root) {
        List<CaseState> out = new ArrayList<>();
        ArrayDeque<CaseState> todo = new ArrayDeque<>(List.of(root));
        Set<String> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            CaseState s = todo.pop();
            if (!seen.add(s.id)) {
                continue;
            }
            out.add(s);
            for (ChildLink c : s.children) {
                CaseState child = store.load(c.caseId);
                if (child != null) {
                    todo.push(child);
                }
            }
        }
        return out;
    }

    private Migration.Verdict verdict(List<CaseState> family, Map<Integer, AppDiff.Result> diffs) {
        CaseState root = family.get(0);
        if (root.status != CaseState.Status.ACTIVE) {
            return new Migration.Verdict(false, "Only running cases move to a new version.");
        }
        int to = apps.slot(root.appKey).version();
        AppDefinition toApp = apps.engine(root.appKey, to).app();
        for (CaseState s : family) {
            if (s.appVersion == to) {
                continue;
            }
            AppDiff.Result d = diffs.computeIfAbsent(s.appVersion, v -> AppDiff.compare(apps.engine(root.appKey, v).app(), toApp));
            Migration.Verdict v = Migration.check(d, toApp, List.of(s));
            if (!v.canMove()) {
                return v;
            }
        }
        return new Migration.Verdict(true, null);
    }

    private Views.UpgradeView upgradeFor(CaseState s, Engine engine, User user) {
        if (!engine.isAdmin(user) || !apps.has(s.appKey) || s.status != CaseState.Status.ACTIVE) {
            return null;
        }
        int to = apps.slot(s.appKey).version();
        if (s.appVersion >= to) {
            return null;
        }
        Store store = new Store();
        Migration.Verdict v = verdict(family(store, rootOf(store, s)), new HashMap<>());
        return new Views.UpgradeView(to, v.canMove(), v.reason());
    }

    private void move(Store store, List<CaseState> family, User user) {
        int to = apps.slot(family.get(0).appKey).version();
        Engine engine = apps.engine(family.get(0).appKey, to);
        for (CaseState s : family) {
            Outcome out = Outcome.empty();
            engine.moveTo(s, to, user, out);
            store.settle(s, out, false, user);
        }
    }

    /** Moves a case (with its parent and sub-cases) to the newest version of its app, if that is safe. */
    @Transactional
    public void moveToNewest(UUID caseId, User user) {
        Store store = new Store();
        CaseState root = rootOf(store, store.loadOrFail(caseId));
        if (!apps.engine(root.appKey, root.appVersion).isAdmin(user)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can move a case to a new version");
        }
        if (root.appVersion >= apps.slot(root.appKey).version()) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This case already follows the newest version");
        }
        List<CaseState> fam = family(store, root);
        Migration.Verdict v = verdict(fam, new HashMap<>());
        if (!v.canMove()) {
            throw new EngineException(EngineException.Kind.CONFLICT, v.reason());
        }
        int from = root.appVersion;
        move(store, fam, user);
        directory.log(user.id(), "cases.moved", root.appKey, "#" + root.number + " from version " + from + " to " + root.appVersion);
    }

    /** For each older version that still has running cases: what changed since and how many can move. */
    public Views.UpgradePlanView upgradePlan(String appKey, User user) {
        requireAdminRole(user);
        AppRegistry.Slot slot = apps.slot(appKey);
        Map<Integer, List<CaseRepository.OnVersion>> byVersion = new TreeMap<>();
        repo.runningOnOlderVersions(appKey, slot.version()).forEach(c -> byVersion.computeIfAbsent(c.version(), k -> new ArrayList<>()).add(c));
        Map<Integer, AppDiff.Result> diffs = new HashMap<>();
        List<Views.VersionPlanView> plans = new ArrayList<>();
        for (var e : byVersion.entrySet()) {
            AppDiff.Result d = diffs.computeIfAbsent(e.getKey(), v -> AppDiff.compare(apps.engine(appKey, v).app(), slot.current()));
            int movable = 0;
            List<Views.BlockedView> blocked = new ArrayList<>();
            for (CaseRepository.OnVersion c : e.getValue()) {
                Store store = new Store();
                CaseState root = store.load(c.id().toString());
                if (root == null) {
                    continue;
                }
                Migration.Verdict v = verdict(family(store, root), diffs);
                if (v.canMove()) {
                    movable++;
                } else if (blocked.size() < 20) {
                    blocked.add(new Views.BlockedView(c.id(), root.number, root.title, v.reason()));
                }
            }
            plans.add(new Views.VersionPlanView(e.getKey(), d.overall().name(), d.overall().advice,
                    d.changes().stream().map(ch -> new Views.ChangeView(ch.kind().name(), ch.sentence())).toList(),
                    e.getValue().size(), movable, blocked));
        }
        return new Views.UpgradePlanView(appKey, slot.current().app().name(), slot.version(), plans);
    }

    /** Moves every running case on one older version that can safely move; the rest stay where they are. */
    @Transactional
    public Views.UpgradeResultView moveAll(String appKey, int fromVersion, User user) {
        requireAdminRole(user);
        AppRegistry.Slot slot = apps.slot(appKey);
        Map<Integer, AppDiff.Result> diffs = new HashMap<>();
        int moved = 0;
        int kept = 0;
        for (CaseRepository.OnVersion c : repo.runningOnOlderVersions(appKey, slot.version())) {
            if (c.version() != fromVersion) {
                continue;
            }
            Store store = new Store();
            CaseState root = store.load(c.id().toString());
            if (root == null) {
                continue;
            }
            List<CaseState> fam = family(store, root);
            if (verdict(fam, diffs).canMove()) {
                move(store, fam, user);
                moved++;
            } else {
                kept++;
            }
        }
        if (moved > 0) {
            directory.log(user.id(), "cases.moved", appKey, moved + " moved from version " + fromVersion + " to " + slot.version()
                    + (kept > 0 ? ", " + kept + " kept" : ""));
        }
        return new Views.UpgradeResultView(moved, kept);
    }

    private static void requireAdminRole(User user) {
        if (!user.admin()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can move cases to a new version");
        }
    }

    // ---------------------------------------------------------------- reading

    public List<Views.CaseSummaryView> cases(User user, String app, String status, String q, boolean children, int offset, int limit) {
        return repo.visibleCases(user.id(), user.groups(), user.admin(), app, status, q, children, offset, limit).stream()
                .map(c -> new Views.CaseSummaryView(c.id(), c.number(), c.appKey(), appName(c.appKey()), c.title(), c.status(), name(c.startedBy()),
                        c.startedAt(), c.updatedAt(), c.parentId(), c.parentNumber(), c.openTasks()))
                .toList();
    }

    public List<Views.InboxView> inbox(User user, boolean includeTaken, String app, int limit) {
        Instant now = Instant.now();
        return repo.inbox(user.id(), user.groups(), includeTaken, app, limit).stream().map(i -> {
            TaskDef t = apps.engine(i.appKey(), i.appVersion()).app().task(i.taskKey());
            boolean mine = user.id().equals(i.claimedBy()) || user.id().equals(i.assignedUser());
            return new Views.InboxView(i.runId(), i.caseId(), i.caseNumber(), i.caseTitle(), i.appKey(), appName(i.appKey()),
                    t == null ? i.taskKey() : t.title(), t == null ? null : t.number(), i.assignedGroup(),
                    i.assignedUser() != null ? name(i.assignedUser()) : i.assignedGroup(), name(i.claimedBy()), mine,
                    i.claimedBy() == null && i.assignedGroup() != null && user.groups().contains(i.assignedGroup()),
                    i.openedAt(), i.dueAt(), i.dueAt() != null && i.dueAt().isBefore(now), i.reason(), i.parentId() != null);
        }).toList();
    }

    public Views.Counts counts(User user) {
        CaseRepository.Counts c = repo.counts(user.id(), user.groups());
        return new Views.Counts(c.mine(), c.queue(), c.overdue(), notices.unreadCount(user.id()));
    }

    public Views.CaseView caseView(UUID caseId, User user) {
        checkCanSee(caseId, user);
        CaseState s = load(caseId);
        Engine engine = apps.engine(s.appKey, s.appVersion);
        AppDefinition app = engine.app();
        Set<String> visible = engine.isAdmin(user) ? app.fields().keySet() : app.fieldsVisibleTo(user.groups());
        Instant now = Instant.now();

        List<Views.StepView> steps = engine.workflow(s).steps().stream().map(st -> step(engine, s, st.key())).toList();
        List<CaseRepository.StoredFile> files = repo.files(caseId);
        List<Views.RunView> runs = new ArrayList<>();
        for (TaskRun r : s.runs) {
            TaskDef t = app.task(r.taskKey);
            boolean open = r.status == TaskRun.Status.OPEN;
            runs.add(new Views.RunView(r.id, r.stepKey, t.number(), t.title(), r.assignedGroup,
                    r.assignedUser != null ? name(r.assignedUser) : r.assignedGroup, r.status.name(),
                    r.reason == null ? "FLOW" : r.reason.name(), r.openedAt, r.openedNote, r.dueAt, open && r.dueAt != null && r.dueAt.isBefore(now),
                    name(r.claimedBy), r.closedAt, r.closedBy == null ? null : name(r.closedBy), r.closedNote,
                    open && engine.canWork(user, r),
                    r.status == TaskRun.Status.SUBMITTED && engine.isAdmin(user),
                    open && r.claimedBy == null && r.assignedGroup != null && user.groups().contains(r.assignedGroup),
                    open && r.claimedBy != null && (user.id().equals(r.claimedBy) || engine.isAdmin(user)),
                    open && engine.isAdmin(user),
                    files.stream().filter(f -> f.runId().equals(r.id)).map(f -> new Views.FileView(f.id(), f.name(), f.size(), f.runId())).toList()));
        }
        List<Views.AnswerView> answers = new ArrayList<>();
        for (FieldDef f : app.fields().values()) {
            if (visible.contains(f.key()) && s.answers.containsKey(f.key()) && s.answers.get(f.key()) != null) {
                Object v = s.answers.get(f.key());
                List<Views.ColumnView> cols = f.isTable() ? f.allColumns().stream().map(app::field).filter(Objects::nonNull)
                        .map(c -> new Views.ColumnView(c.key(), c.label(), c.type())).toList() : List.of();
                answers.add(new Views.AnswerView(f.key(), f.label(), Values.display(f, v), v, f.type(), cols));
            }
        }
        List<Views.EventView> events = repo.events(caseId).stream().map(e -> Views.event(e, visible)).toList();
        Views.CaseRefView parent = s.parentId == null ? null : repo.ref(UUID.fromString(s.parentId))
                .map(p -> new Views.CaseRefView(p.id(), p.number(), p.title())).orElse(null);
        List<Views.ChildView> children = new ArrayList<>();
        Set<String> current = new HashSet<>();
        s.children.stream().filter(c -> c.round == s.rounds.getOrDefault(c.stepKey, 0)).forEach(c -> current.add(c.caseId));
        for (CaseRepository.ChildRow c : repo.children(caseId)) {
            if (!current.contains(c.id().toString()) && !"ACTIVE".equals(c.status())) {
                continue; // older rounds that finished are in the history, not the list
            }
            children.add(new Views.ChildView(c.id(), c.number(), c.title(), c.status(), c.parentStep(), engine.stepTitle(s, c.parentStep()), c.item(), c.openTasks()));
        }
        return new Views.CaseView(caseId, s.number, s.appKey, appName(s.appKey), s.title, s.status.name(), s.appVersion,
                apps.has(s.appKey) ? apps.slot(s.appKey).version() : s.appVersion,
                name(s.startedBy), s.startedAt, steps, runs, answers, events, repo.auditTrailIntact(caseId), engine.isAdmin(user), parent, children,
                upgradeFor(s, engine, user));
    }

    public Views.FormView form(String runId, User user, Map<String, Object> draft, boolean editMode) {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        checkCanSee(caseId, user);
        CaseState s = load(caseId);
        Engine engine = apps.engine(s.appKey, s.appVersion);
        TaskRun run = s.run(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        TaskDef task = engine.app().task(run.taskKey);
        ResolvedForm form = editMode ? engine.editForm(s, run, user) : engine.form(s, run, user, draft);
        boolean open = run.status == TaskRun.Status.OPEN;
        boolean canWork = open && engine.canWork(user, run);

        TaskDef.ReturnButton rb = task.buttons().returnButton();
        TaskDef.RejectButton rj = task.buttons().rejectButton();
        Views.ButtonsView buttons = new Views.ButtonsView(task.buttons().submitLabel(),
                rb == null ? null : new Views.ReturnView(rb.label(), rb.to().stream().map(k -> step(engine, s, k)).toList(), rb.commentRequired()),
                rj == null ? null : new Views.RejectView(rj.label(), rj.reasonRequired()));
        List<Views.FileView> files = repo.files(caseId).stream().filter(f -> f.runId().equals(runId))
                .map(f -> new Views.FileView(f.id(), f.name(), f.size(), f.runId())).toList();
        Views.CaseRefView parent = s.parentId == null ? null : repo.ref(UUID.fromString(s.parentId))
                .map(p -> new Views.CaseRefView(p.id(), p.number(), p.title())).orElse(null);
        return new Views.FormView(runId, caseId, s.number, s.title, appName(s.appKey), run.status.name(), task.number(), task.title(), task.description(),
                run.openedNote, canWork, editMode, run.assignedUser != null ? name(run.assignedUser) : run.assignedGroup, name(run.claimedBy),
                open && run.claimedBy == null && run.assignedGroup != null && user.groups().contains(run.assignedGroup),
                open && run.claimedBy != null && (user.id().equals(run.claimedBy) || engine.isAdmin(user)),
                run.dueAt, open && run.dueAt != null && run.dueAt.isBefore(Instant.now()),
                form.sections(), buttons, new Views.AttachmentsView(task.attachments().allowed(), task.attachments().maxFiles(), files, props.uploadMaxMbOrDefault()), parent);
    }

    private Views.StepView step(Engine engine, CaseState s, String stepKey) {
        WorkflowDef.StepDef st = engine.workflow(s).step(stepKey);
        CaseState.StepStatus status = s.steps.get(stepKey);
        if (st != null && st.isSubflow()) {
            List<ChildLink> kids = s.currentChildren(stepKey);
            String who = kids.isEmpty() ? "Sub-workflow" : kids.size() + " child case" + (kids.size() == 1 ? "" : "s");
            return new Views.StepView(stepKey, null, engine.stepTitle(s, stepKey), who, status == null ? null : status.name(), "subflow");
        }
        TaskDef t = engine.app().task(st == null ? stepKey : st.task());
        return new Views.StepView(stepKey, t.number(), t.title(), t.assigneeLabel(), status == null ? null : status.name(), "task");
    }

    private void checkCanSee(UUID caseId, User user) {
        if (!repo.canSee(caseId, user.id(), user.groups(), user.admin())) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such case, or you can't see it");
        }
    }

    private String name(String userId) {
        return userId == null ? null : directory.name(userId);
    }

    private static EngineException notFound(String message) {
        return new EngineException(EngineException.Kind.NOT_FOUND, message);
    }

}
