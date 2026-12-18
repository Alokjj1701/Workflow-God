package io.workflowgod.server.cases;

import io.workflowgod.core.engine.CaseState;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Loads a case, lets the engine change it, and saves the result and its history in one transaction. */
@Service
public class CaseService {

    private final AppRegistry apps;
    private final CaseRepository repo;
    private final WgProperties props;

    public CaseService(AppRegistry apps, CaseRepository repo, WgProperties props) {
        this.apps = apps;
        this.repo = repo;
        this.props = props;
    }

    // ---------------------------------------------------------------- people

    public User user(String id) {
        if (id == null || id.isBlank()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Pick who you are first");
        }
        User u = apps.users().get(id);
        if (u == null) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "There is no person '" + id + "'");
        }
        return u;
    }

    public List<Views.Me> people() {
        return apps.users().values().stream().map(this::me).toList();
    }

    public Views.Me me(User u) {
        Engine e = apps.engine();
        List<String> starters = e.app().app().whoCanStart();
        return new Views.Me(u.id(), u.name(), List.copyOf(u.groups()), e.isAdmin(u), starters.isEmpty() || u.inAny(starters));
    }

    public Views.AppInfoView appInfo() {
        AppDefinition a = apps.current();
        List<Views.TaskInfo> tasks = a.tasksInOrder().values().stream()
                .map(t -> new Views.TaskInfo(t.key(), t.number(), t.title(), t.assignedGroup())).toList();
        return new Views.AppInfoView(a.app().name(), a.app().description(), apps.currentVersion(), a.contentHash(), tasks);
    }

    // ---------------------------------------------------------------- actions

    @Transactional
    public UUID start(User user) {
        Outcome out = Outcome.empty();
        UUID id = UUID.randomUUID();
        CaseState s = apps.engine().start(id.toString(), repo.nextCaseNumber(), apps.currentVersion(), user, out);
        repo.insert(s, out);
        return id;
    }

    @Transactional
    public UUID submit(String runId, Map<String, Object> answers, User user) {
        return onRun(runId, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.submit(s.state(), runId, answers, user, out);
            return out;
        });
    }

    @Transactional
    public UUID sendBack(String runId, String to, String comment, User user) {
        return onRun(runId, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.sendBack(s.state(), runId, to, comment, user, out);
            return out;
        });
    }

    @Transactional
    public UUID reject(String runId, String reason, User user) {
        return onRun(runId, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.reject(s.state(), runId, reason, user, out);
            return out;
        });
    }

    @Transactional
    public UUID edit(String runId, Map<String, Object> answers, String reason, User user) {
        return onRun(runId, (engine, s) -> {
            Outcome out = Outcome.empty();
            engine.edit(s.state(), runId, answers, reason, user, out);
            return out;
        });
    }

    @Transactional
    public void reopen(UUID caseId, String step, Engine.ReopenMode mode, boolean keepAnswers, String reason, User user) {
        CaseRepository.Loaded loaded = load(caseId);
        Engine engine = apps.engine(loaded.state().appVersion);
        Outcome out = Outcome.empty();
        engine.reopen(loaded.state(), step, mode, keepAnswers, reason, user, out);
        repo.update(loaded.state(), loaded.lockVersion(), out);
    }

    public List<Views.StepView> reopenPreview(UUID caseId, String step, Engine.ReopenMode mode, User user) {
        CaseRepository.Loaded loaded = load(caseId);
        Engine engine = apps.engine(loaded.state().appVersion);
        if (!engine.isAdmin(user)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can reopen");
        }
        return engine.reopenPreview(step, mode).stream().map(k -> step(engine.app(), loaded.state(), k)).toList();
    }

    @Transactional
    public Views.FileView attach(String runId, MultipartFile file, User user) throws IOException {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        CaseRepository.Loaded loaded = load(caseId);
        UUID fileId = UUID.randomUUID();
        String name = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank() ? "file" : Path.of(file.getOriginalFilename()).getFileName().toString();
        Outcome out = Outcome.empty();
        apps.engine(loaded.state().appVersion).attach(loaded.state(), runId, fileId.toString(), name, user, out);
        Path dir = props.filePath().resolve(caseId.toString());
        Files.createDirectories(dir);
        Path target = dir.resolve(fileId.toString());
        file.transferTo(target.toAbsolutePath());
        repo.insertFile(new CaseRepository.StoredFile(fileId, caseId, runId, name, file.getContentType(), file.getSize(),
                props.filePath().relativize(target).toString(), user.id()));
        repo.update(loaded.state(), loaded.lockVersion(), out);
        return new Views.FileView(fileId, name, file.getSize(), runId);
    }

    public record FileDownload(String name, String contentType, Path path) {
    }

    public FileDownload download(UUID fileId, User user) {
        CaseRepository.StoredFile f = repo.file(fileId).orElseThrow(() -> notFound("There is no such file"));
        checkCanSee(f.caseId(), user);
        return new FileDownload(f.name(), f.contentType(), props.filePath().resolve(f.storagePath()));
    }

    private interface Action {
        Outcome apply(Engine engine, CaseRepository.Loaded loaded);
    }

    private UUID onRun(String runId, Action action) {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        CaseRepository.Loaded loaded = load(caseId);
        Engine engine = apps.engine(loaded.state().appVersion);
        Outcome out = action.apply(engine, loaded);
        repo.update(loaded.state(), loaded.lockVersion(), out);
        return caseId;
    }

    private CaseRepository.Loaded load(UUID caseId) {
        return repo.find(caseId).orElseThrow(() -> notFound("There is no such case"));
    }

    // ---------------------------------------------------------------- reading

    public List<Views.CaseSummaryView> cases(User user) {
        boolean admin = apps.engine().isAdmin(user);
        return repo.visibleCases(user.id(), user.groups(), admin).stream()
                .map(c -> new Views.CaseSummaryView(c.id(), c.number(), c.title(), c.status(), name(c.startedBy()), c.startedAt(), c.updatedAt()))
                .toList();
    }

    public List<Views.InboxView> inbox(User user) {
        return repo.inbox(user.groups()).stream().map(i -> {
            TaskDef t = apps.current().task(i.taskKey());
            return new Views.InboxView(i.runId(), i.caseId(), i.caseNumber(), i.caseTitle(),
                    t == null ? i.taskKey() : t.title(), t == null ? null : t.number(), i.assignedGroup(), i.openedAt());
        }).toList();
    }

    public Views.CaseView caseView(UUID caseId, User user) {
        checkCanSee(caseId, user);
        CaseState s = load(caseId).state();
        Engine engine = apps.engine(s.appVersion);
        AppDefinition app = engine.app();
        Set<String> visible = engine.isAdmin(user) ? app.fields().keySet() : app.fieldsVisibleTo(user.groups());

        List<Views.StepView> steps = app.startWorkflow().steps().stream().map(st -> step(app, s, st.key())).toList();
        List<CaseRepository.StoredFile> files = repo.files(caseId);
        List<Views.RunView> runs = new ArrayList<>();
        for (TaskRun r : s.runs) {
            TaskDef t = app.task(r.taskKey);
            runs.add(new Views.RunView(r.id, r.stepKey, t.number(), t.title(), r.assignedGroup, r.status.name(), r.openedAt, r.openedNote,
                    r.closedAt, r.closedBy == null ? null : name(r.closedBy), r.closedNote,
                    r.status == TaskRun.Status.OPEN && engine.canWork(user, r),
                    r.status == TaskRun.Status.SUBMITTED && engine.isAdmin(user),
                    files.stream().filter(f -> f.runId().equals(r.id)).map(f -> new Views.FileView(f.id(), f.name(), f.size(), f.runId())).toList()));
        }
        List<Views.AnswerView> answers = new ArrayList<>();
        for (FieldDef f : app.fields().values()) {
            if (visible.contains(f.key()) && s.answers.containsKey(f.key())) {
                Object v = s.answers.get(f.key());
                answers.add(new Views.AnswerView(f.key(), f.label(), Values.display(f, v), v));
            }
        }
        List<Views.EventView> events = repo.events(caseId).stream().map(e -> Views.event(e, visible)).toList();
        return new Views.CaseView(caseId, s.number, s.title, s.status.name(), s.appVersion, apps.currentVersion(),
                name(s.startedBy), s.startedAt, steps, runs, answers, events, repo.auditTrailIntact(caseId), engine.isAdmin(user));
    }

    public Views.FormView form(String runId, User user, Map<String, Object> draft, boolean editMode) {
        UUID caseId = repo.caseIdForRun(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        checkCanSee(caseId, user);
        CaseState s = load(caseId).state();
        Engine engine = apps.engine(s.appVersion);
        TaskRun run = s.run(runId).orElseThrow(() -> notFound("There is no task run " + runId));
        TaskDef task = engine.app().task(run.taskKey);
        ResolvedForm form = editMode ? engine.editForm(s, run, user) : engine.form(s, run, user, draft);
        boolean canWork = run.status == TaskRun.Status.OPEN && engine.canWork(user, run);

        TaskDef.ReturnButton rb = task.buttons().returnButton();
        TaskDef.RejectButton rj = task.buttons().rejectButton();
        Views.ButtonsView buttons = new Views.ButtonsView(task.buttons().submitLabel(),
                rb == null ? null : new Views.ReturnView(rb.label(), rb.to().stream().map(k -> step(engine.app(), s, k)).toList(), rb.commentRequired()),
                rj == null ? null : new Views.RejectView(rj.label(), rj.reasonRequired()));
        List<Views.FileView> files = repo.files(caseId).stream().filter(f -> f.runId().equals(runId))
                .map(f -> new Views.FileView(f.id(), f.name(), f.size(), f.runId())).toList();
        return new Views.FormView(runId, caseId, s.number, s.title, run.status.name(), task.number(), task.title(), task.description(),
                run.openedNote, canWork, editMode, form.sections(), buttons,
                new Views.AttachmentsView(task.attachments().allowed(), task.attachments().maxFiles(), files));
    }

    private Views.StepView step(AppDefinition app, CaseState s, String stepKey) {
        WorkflowDef.StepDef st = app.startWorkflow().step(stepKey);
        TaskDef t = app.task(st.task());
        CaseState.StepStatus status = s.steps.get(stepKey);
        return new Views.StepView(stepKey, t.number(), t.title(), t.assignedGroup(), status == null ? null : status.name());
    }

    private void checkCanSee(UUID caseId, User user) {
        if (!repo.canSee(caseId, user.id(), user.groups(), apps.engine().isAdmin(user))) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such case, or you can't see it");
        }
    }

    private String name(String userId) {
        User u = apps.users().get(userId);
        return u == null ? userId : u.name();
    }

    private static EngineException notFound(String message) {
        return new EngineException(EngineException.Kind.NOT_FOUND, message);
    }
}
