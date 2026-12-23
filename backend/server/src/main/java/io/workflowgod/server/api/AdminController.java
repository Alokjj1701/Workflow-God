package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.Accounts;
import io.workflowgod.server.auth.AdminHistory;
import io.workflowgod.server.auth.ApiTokens;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.cases.CaseRepository;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.cases.Views;
import io.workflowgod.server.reports.Reports;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** User provisioning for admins: list, create, change, switch off, reset passwords and load people from CSV. */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    /** A person as the People screen shows them. No password hash. */
    public record PersonView(String id, String name, String email, String role, boolean active, boolean test, List<String> groups,
                             boolean mustChangePassword, boolean locked, Instant lastLoginAt, Instant createdAt) {
        static PersonView of(Directory.Person p) {
            return new PersonView(p.id(), p.name(), p.email(), p.role().name(), p.active(), p.test(), List.copyOf(p.groups()),
                    p.mustChangePassword(), p.locked(Instant.now()), p.lastLoginAt(), p.createdAt());
        }
    }

    public record PageView(List<PersonView> people, int total) {
    }

    public record GroupView(String name, List<String> apps, int members) {
    }

    public record CreatedView(PersonView person, String temporaryPassword) {
    }

    public record ActiveBody(boolean active) {
    }

    public record ImportView(int created, int updated, int unchanged, List<String> problems, List<CreatedView> temporaryPasswords) {
    }

    private final Accounts accounts;
    private final Directory directory;
    private final AppRegistry apps;

    private final AdminHistory history;

    private final CaseService cases;

    private final ApiTokens apiTokens;
    private final Reports reports;

    public AdminController(Accounts accounts, Directory directory, AppRegistry apps, AdminHistory history,
                           CaseService cases, Reports reports,
                           ApiTokens apiTokens) {
        this.apiTokens = apiTokens;
        this.reports = reports;
        this.cases = cases;
        this.history = history;
        this.accounts = accounts;
        this.directory = directory;
        this.apps = apps;
    }

    private static Directory.Person admin(Directory.Person me) {
        if (me.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can look after people");
        }
        return me;
    }

    public record HistoryEntry(Instant at, String actorId, String actorName, String action, String label, String group,
                               String targetId, String targetName, String detail) {
    }

    public record HistoryView(List<HistoryEntry> entries, boolean intact) {
    }

    /** Someone's current or next out-of-office period, or nothing. */
    @GetMapping("/users/{id}/away")
    public Views.AwayView away(Directory.Person me, @PathVariable String id) {
        admin(me);
        directory.find(id).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no person '" + id + "'"));
        return cases.awayView(id);
    }

    @PutMapping("/users/{id}/away")
    public Views.AwayView setAway(Directory.Person me, @PathVariable String id, @RequestBody ApiController.AwayRequest req) {
        admin(me);
        directory.find(id).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no person '" + id + "'"));
        return cases.setAway(id, req.delegate(), req.startsOn(), req.endsOn(), req.note(), me.asUser());
    }

    @DeleteMapping("/users/{id}/away")
    public ResponseEntity<Void> cancelAway(Directory.Person me, @PathVariable String id) {
        admin(me);
        cases.cancelAway(id, me.asUser());
        return ResponseEntity.noContent().build();
    }

    /** Figures for one app: cases, how long they take, where work waits, and weekly flow. */
    @GetMapping("/reports")
    public Reports.Report report(Directory.Person me, @RequestParam(required = false) String app) {
        admin(me);
        return reports.report(app);
    }

    public record TokenBody(String person, String name, List<String> scopes, Integer days) {
    }

    public record TokenView(long id, String personId, String person, String name, String last4, List<String> scopes, String createdBy,
                            Instant createdAt, Instant expiresAt, Instant lastUsedAt, boolean live) {
    }

    public record CreatedTokenView(TokenView info, String token) {
    }

    private TokenView tokenView(ApiTokens.TokenInfo t) {
        return new TokenView(t.id(), t.userId(), directory.name(t.userId()), t.name(), t.last4(), t.scopes(), directory.name(t.createdBy()),
                t.createdAt(), t.expiresAt(), t.lastUsedAt(), t.live());
    }

    /** Access tokens other systems use, live or ended but not revoked. Never the tokens themselves. */
    @GetMapping("/tokens")
    public List<TokenView> tokens(Directory.Person me) {
        admin(me);
        return apiTokens.list().stream().map(this::tokenView).toList();
    }

    /** Makes an access token that acts as one person. The token is in this answer only. */
    @PostMapping("/tokens")
    public CreatedTokenView createToken(Directory.Person me, @RequestBody TokenBody body) {
        admin(me);
        Directory.Person owner = directory.find(body.person() == null ? "" : body.person().strip()).filter(Directory.Person::active)
                .orElseThrow(() -> new EngineException(EngineException.Kind.INVALID, "Pick an active person for the token to act as", Map.of("person", "Required")));
        var created = apiTokens.create(owner, body.name(), body.scopes(), body.days() == null ? 90 : body.days(), me.id());
        directory.log(me.id(), "apitoken.created", owner.id(), created.info().name() + " (" + String.join(", ", created.info().scopes())
                + "), ends " + created.info().expiresAt().toString().substring(0, 10));
        return new CreatedTokenView(tokenView(created.info()), created.token());
    }

    @DeleteMapping("/tokens/{id}")
    public void revokeToken(Directory.Person me, @PathVariable long id) {
        admin(me);
        String owner = apiTokens.revoke(id)
                .orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is no such access token"));
        directory.log(me.id(), "apitoken.revoked", owner, "token " + id);
    }

    public record BulkBody(List<String> runIds, String to, String note) {
    }

    /** Every open task in running cases, filtered, for rebalancing work. */
    @GetMapping("/work")
    public Views.WorkPageView work(Directory.Person me, @RequestParam(required = false) String app,
                                                               @RequestParam(required = false) String task, @RequestParam(required = false) String holder,
                                                               @RequestParam(required = false) String group, @RequestParam(defaultValue = "false") boolean overdue,
                                                               @RequestParam(defaultValue = "false") boolean unheld, @RequestParam(required = false) String q,
                                                               @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "100") int limit) {
        admin(me);
        return cases.openWork(me.asUser(), new CaseRepository.WorkFilter(app, task, holder, group, overdue, unheld, q),
                offset, limit);
    }

    /** Gives the picked tasks to one person, or with no {@code to} puts them back in their team's queue. */
    @PostMapping("/work/reassign")
    public Views.BulkResultView reassign(Directory.Person me, @RequestBody BulkBody body) {
        admin(me);
        return cases.bulkReassign(body.runIds(), body.to(), body.note(), me.asUser());
    }

    /** Who did what outside cases, newest first, with a check that nothing in it was changed. */
    @GetMapping("/history")
    public HistoryView history(Directory.Person me, @RequestParam(required = false) String group, @RequestParam(required = false) String q,
                               @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "50") int limit) {
        admin(me);
        List<HistoryEntry> entries = history.list(group, q, offset, limit).stream().map(e -> new HistoryEntry(e.at(), e.actorId(),
                e.actorId() == null ? "System" : directory.name(e.actorId()), e.action(), e.label(), e.group(),
                e.targetId(), e.targetId() == null || e.action().startsWith("design.") || e.action().startsWith("case") ? e.targetId() : directory.name(e.targetId()),
                e.detail())).toList();
        return new HistoryView(entries, offset == 0 ? history.intact() : true);
    }

    @GetMapping("/users")
    public PageView users(Directory.Person me, @RequestParam(required = false) String q, @RequestParam(required = false) String group,
                          @RequestParam(required = false) String role, @RequestParam(required = false) Boolean active,
                          @RequestParam(required = false) Boolean test, @RequestParam(defaultValue = "0") int offset,
                          @RequestParam(defaultValue = "50") int limit) {
        admin(me);
        Directory.Page p = directory.search(q, group, role, active, test, offset, limit);
        return new PageView(p.people().stream().map(PersonView::of).toList(), p.total());
    }

    @GetMapping("/users/{id}")
    public PersonView user(Directory.Person me, @PathVariable String id) {
        admin(me);
        return directory.find(id).map(PersonView::of).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is nobody with the id " + id));
    }

    @PostMapping("/users")
    public CreatedView create(Directory.Person me, @RequestBody Accounts.PersonRequest req) {
        Accounts.Created c = accounts.create(admin(me), req);
        return new CreatedView(PersonView.of(c.person()), c.temporaryPassword());
    }

    @PutMapping("/users/{id}")
    public PersonView update(Directory.Person me, @PathVariable String id, @RequestBody Accounts.PersonRequest req) {
        Directory.Person admin = admin(me);
        Set<String> before = directory.find(id).map(Directory.Person::groups).orElse(Set.of());
        Directory.Person after = accounts.update(admin, id, req);
        // Team tasks they had taken from a team they're no longer in go back to that team's queue.
        Set<String> left = new HashSet<>(before);
        left.removeAll(after.groups());
        if (!left.isEmpty()) {
            cases.handBackFrom(id, left, admin.asUser());
        }
        return PersonView.of(after);
    }

    /** The person after the change, and, when switched off, what became of their open tasks. */
    public record ActiveResult(PersonView person, int backInQueue, int stillWithThem) {
    }

    @PutMapping("/users/{id}/active")
    public ActiveResult active(Directory.Person me, @PathVariable String id, @RequestBody ActiveBody body) {
        Directory.Person admin = admin(me);
        PersonView p = PersonView.of(accounts.setActive(admin, id, body.active()));
        if (body.active()) {
            return new ActiveResult(p, 0, 0);
        }
        CaseService.HandBack h = cases.handBackFrom(id, admin.asUser());
        return new ActiveResult(p, h.backInQueue(), h.stillWithThem());
    }

    @PostMapping("/users/{id}/reset-password")
    public Map<String, String> reset(Directory.Person me, @PathVariable String id) {
        return Map.of("temporaryPassword", accounts.resetPassword(admin(me), id));
    }

    @PostMapping(value = "/users/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportView importFile(Directory.Person me, @RequestParam("file") MultipartFile file,
                                 @RequestParam(value = "defaultPassword", required = false) String defaultPassword,
                                 @RequestParam(value = "test", defaultValue = "false") boolean test) throws IOException {
        return importCsv(me, new String(file.getBytes(), StandardCharsets.UTF_8), defaultPassword, test);
    }

    public record ImportBody(String csv, String defaultPassword, Boolean test) {
    }

    @PostMapping(value = "/users/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ImportView importJson(Directory.Person me, @RequestBody ImportBody body) {
        return importCsv(me, body.csv(), body.defaultPassword(), Boolean.TRUE.equals(body.test()));
    }

    private ImportView importCsv(Directory.Person me, String csv, String defaultPassword, boolean test) {
        Accounts.ImportResult r = accounts.importCsv(admin(me), csv, defaultPassword, test);
        return new ImportView(r.created(), r.updated(), r.unchanged(), r.problems(),
                r.withTemporaryPasswords().stream().map(c -> new CreatedView(PersonView.of(c.person()), c.temporaryPassword())).toList());
    }

    @DeleteMapping("/users/test")
    public Map<String, Integer> deleteTest(Directory.Person me) {
        return Map.of("deleted", accounts.deleteTestUsers(admin(me)));
    }

    @GetMapping("/groups")
    public List<GroupView> groups(Directory.Person me) {
        admin(me);
        Map<String, Integer> counts = directory.groupCounts();
        return apps.groupApps().entrySet().stream().map(e -> new GroupView(e.getKey(), e.getValue(), counts.getOrDefault(e.getKey(), 0))).toList();
    }
}
