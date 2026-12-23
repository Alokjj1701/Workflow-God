package io.workflowgod.server.api;

import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.cases.Comments;
import io.workflowgod.server.cases.TaskDrafts;
import io.workflowgod.server.cases.Views;
import io.workflowgod.server.notify.NotificationService;
import io.workflowgod.server.prefs.SavedViews;
import io.workflowgod.server.setup.Welcome;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The HTTP API the React client uses for cases and tasks. Who is calling comes from the signed-in
 * session (see AuthFilter): a {@code User} parameter is always the signed-in person.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    @Autowired
    private Welcome welcome;

    @Autowired
    private TaskDrafts drafts;

    private final CaseService cases;
    private final NotificationService notices;
    private final Directory directory;
    private final Comments comments;
    private final SavedViews views;

    public ApiController(CaseService cases, NotificationService notices, Directory directory, Comments comments,
                         SavedViews views) {
        this.comments = comments;
        this.views = views;
        this.cases = cases;
        this.notices = notices;
        this.directory = directory;
    }

    @GetMapping("/me")
    public Views.Me me(Directory.Person me) {
        return cases.me(me);
    }

    public record Preferences(Boolean emailNotifications) {
    }

    public record AwayRequest(LocalDate startsOn, LocalDate endsOn, String delegate, String note) {
    }

    @PutMapping("/me/away")
    public Views.Me setAway(Directory.Person me, @RequestBody AwayRequest req) {
        cases.setAway(me.id(), req.delegate(), req.startsOn(), req.endsOn(), req.note(), me.asUser());
        return cases.me(directory.find(me.id()).orElseThrow());
    }

    @DeleteMapping("/me/away")
    public Views.Me cancelAway(Directory.Person me) {
        cases.cancelAway(me.id(), me.asUser());
        return cases.me(directory.find(me.id()).orElseThrow());
    }

    /** Find a colleague by name, to pick who covers while you are away. */
    @GetMapping("/people")
    public List<Views.PersonRef> people(@RequestParam(required = false) String q, User me) {
        return cases.findPeople(q);
    }

    public record WelcomeBody(boolean seen) {
    }

    /** Marks the first-time welcome as seen, or (seen false) shows it again next time. */
    @PutMapping("/me/welcome")
    public Views.Me welcome(Directory.Person me, @RequestBody WelcomeBody body) {
        if (body.seen()) {
            welcome.markSeen(me.id());
        } else {
            welcome.reset(me.id());
        }
        return cases.me(me);
    }

    @PutMapping("/me/preferences")
    public Views.Me preferences(Directory.Person me, @RequestBody Preferences body) {
        if (body.emailNotifications() != null) {
            directory.setEmailNotifications(me.id(), body.emailNotifications());
        }
        return cases.me(directory.find(me.id()).orElseThrow());
    }

    @GetMapping("/apps")
    public List<Views.AppRef> apps(User me) {
        return cases.appRefs(me);
    }

    @GetMapping("/app")
    public Views.AppInfoView app(@RequestParam(required = false) String key) {
        return cases.appInfo(key);
    }

    @GetMapping("/inbox")
    public List<Views.InboxView> inbox(User me, @RequestParam(defaultValue = "false") boolean includeTaken,
                                       @RequestParam(required = false) String app, @RequestParam(defaultValue = "300") int limit) {
        return cases.inbox(me, includeTaken, app, limit);
    }

    @GetMapping("/counts")
    public Views.Counts counts(User me) {
        return cases.counts(me);
    }

    @GetMapping("/cases")
    public List<Views.CaseSummaryView> list(User me, @RequestParam(required = false) String app, @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean children,
                                            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "100") int limit) {
        return cases.cases(me, app, status, q, children, offset, limit);
    }

    public record StartRequest(String app) {
    }

    @PostMapping("/cases")
    public Views.CaseView start(User me, @RequestBody(required = false) StartRequest req, @RequestParam(required = false) String app) {
        String key = app != null ? app : req == null ? null : req.app();
        return cases.caseView(cases.start(me, key), me);
    }

    @GetMapping("/cases/{id}")
    public Views.CaseView get(@PathVariable UUID id, User me) {
        return cases.caseView(id, me);
    }

    public record ReopenRequest(String step, String mode, Boolean keepAnswers, String reason) {
        Engine.ReopenMode modeOrDefault() {
            return "only_this".equalsIgnoreCase(mode) ? Engine.ReopenMode.ONLY_THIS : Engine.ReopenMode.FROM_HERE;
        }
    }

    @PostMapping("/cases/{id}/reopen/preview")
    public List<Views.StepView> reopenPreview(@PathVariable UUID id, @RequestBody ReopenRequest req, User me) {
        return cases.reopenPreview(id, req.step(), req.modeOrDefault(), me);
    }

    @PostMapping("/cases/{id}/reopen")
    public Views.CaseView reopen(@PathVariable UUID id, @RequestBody ReopenRequest req, User me) {
        cases.reopen(id, req.step(), req.modeOrDefault(), req.keepAnswers() == null || req.keepAnswers(), req.reason(), me);
        return cases.caseView(id, me);
    }

    @PostMapping("/cases/{id}/move-to-newest")
    public Views.CaseView moveToNewest(@PathVariable UUID id, User me) {
        cases.moveToNewest(id, me);
        return cases.caseView(id, me);
    }

    @GetMapping("/apps/{key}/upgrade")
    public Views.UpgradePlanView upgradePlan(@PathVariable String key, User me) {
        return cases.upgradePlan(key, me);
    }

    public record MoveAllRequest(int fromVersion) {
    }

    @PostMapping("/apps/{key}/upgrade")
    public Views.UpgradeResultView moveAll(@PathVariable String key, @RequestBody MoveAllRequest req, User me) {
        return cases.moveAll(key, req.fromVersion(), me);
    }

    @GetMapping("/runs/{runId}/form")
    public Views.FormView form(@PathVariable String runId, @RequestParam(defaultValue = "false") boolean edit, User me) {
        return cases.form(runId, me, null, edit);
    }

    public record AnswersRequest(Map<String, Object> answers, String reason) {
    }

    /** The form again with unsaved answers applied, so visibility and required rules update as someone types. */
    @PostMapping("/runs/{runId}/form")
    public Views.FormView formWithDraft(@PathVariable String runId, @RequestParam(defaultValue = "false") boolean edit,
                                        @RequestBody AnswersRequest req, User me) {
        return cases.form(runId, me, req.answers() == null ? Map.of() : req.answers(), edit);
    }

    /** Answers typed but not sent yet, kept as the person types; null when there are none. */
    @GetMapping("/runs/{runId}/draft")
    public TaskDrafts.Draft draft(@PathVariable String runId, User me) {
        return drafts.get(runId, me);
    }

    @PutMapping("/runs/{runId}/draft")
    public TaskDrafts.Draft saveDraft(@PathVariable String runId, @RequestBody AnswersRequest req, User me) {
        return drafts.save(runId, me, req.answers());
    }

    @DeleteMapping("/runs/{runId}/draft")
    public void discardDraft(@PathVariable String runId, User me) {
        drafts.discard(runId, me);
    }

    @PostMapping("/runs/{runId}/submit")
    public Views.CaseView submit(@PathVariable String runId, @RequestBody AnswersRequest req, User me) {
        UUID caseId = cases.submit(runId, req.answers() == null ? Map.of() : req.answers(), me);
        drafts.clear(runId);
        return cases.caseView(caseId, me);
    }

    @PostMapping("/runs/{runId}/edit")
    public Views.CaseView edit(@PathVariable String runId, @RequestBody AnswersRequest req, User me) {
        return cases.caseView(cases.edit(runId, req.answers() == null ? Map.of() : req.answers(), req.reason(), me), me);
    }

    public record SendBackRequest(String to, String comment) {
    }

    @PostMapping("/runs/{runId}/return")
    public Views.CaseView sendBack(@PathVariable String runId, @RequestBody SendBackRequest req, User me) {
        UUID caseId = cases.sendBack(runId, req.to(), req.comment(), me);
        drafts.clear(runId);
        return cases.caseView(caseId, me);
    }

    public record RejectRequest(String reason) {
    }

    @PostMapping("/runs/{runId}/reject")
    public Views.CaseView reject(@PathVariable String runId, @RequestBody RejectRequest req, User me) {
        UUID caseId = cases.reject(runId, req.reason(), me);
        drafts.clear(runId);
        return cases.caseView(caseId, me);
    }

    /** Takes a task from the group's queue so nobody else works on it at the same time. */
    @PostMapping("/runs/{runId}/claim")
    public Views.FormView claim(@PathVariable String runId, User me) {
        cases.claim(runId, me);
        return cases.form(runId, me, null, false);
    }

    @PostMapping("/runs/{runId}/release")
    public Views.FormView release(@PathVariable String runId, User me) {
        cases.release(runId, me);
        return cases.form(runId, me, null, false);
    }

    public record AssignRequest(String to, String note) {
    }

    /** Admins: give a task to one person (cover for absence or rebalancing). */
    @PostMapping("/runs/{runId}/assign")
    public Views.CaseView assign(@PathVariable String runId, @RequestBody AssignRequest req, User me) {
        if (req.to() == null || req.to().isBlank()) {
            throw new EngineException(EngineException.Kind.INVALID, "Say who to give the task to", Map.of("to", "Required"));
        }
        return cases.caseView(cases.assign(runId, req.to().strip(), req.note(), me), me);
    }

    public record ViewBody(String screen, String name, Map<String, Object> filters) {
    }

    /** Your saved searches and filters for one screen ({@code home}, or {@code work} for admins). */
    @GetMapping("/me/views")
    public List<SavedViews.View> views(@RequestParam String screen, User me) {
        return views.list(me, screen);
    }

    @PutMapping("/me/views")
    public SavedViews.View saveView(@RequestBody ViewBody body, User me) {
        return views.save(me, body.screen(), body.name(), body.filters());
    }

    @DeleteMapping("/me/views/{id}")
    public void deleteView(@PathVariable long id, User me) {
        views.delete(me, id);
    }

    public record CommentBody(String body, String runId) {
    }

    @GetMapping("/cases/{id}/comments")
    public List<Views.CommentView> comments(@PathVariable UUID id, User me) {
        return comments.list(id, me);
    }

    /** Adds a comment; {@code @login} in the text tells that person if they can see the case. */
    @PostMapping("/cases/{id}/comments")
    public Views.CommentPostView comment(@PathVariable UUID id, @RequestBody CommentBody body, User me) {
        return comments.add(id, body.runId(), body.body(), me);
    }

    /** Uploads a file: a task attachment, or with ?field= a file for that question on the form. */
    @PostMapping(value = "/runs/{runId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Views.FileView upload(@PathVariable String runId, @RequestParam("file") MultipartFile file,
                                 @RequestParam(value = "field", required = false) String field, User me) throws IOException {
        return cases.attach(runId, file, field, me);
    }

    @GetMapping("/files/{id}")
    public ResponseEntity<FileSystemResource> download(@PathVariable UUID id, User me) {
        CaseService.FileDownload f = cases.download(id, me);
        MediaType type = f.contentType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(f.contentType());
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(f.path()));
    }

    // ---------------------------------------------------------------- notifications

    @GetMapping("/notifications")
    public List<NotificationService.Notice> notifications(User me, @RequestParam(defaultValue = "false") boolean unread,
                                                          @RequestParam(defaultValue = "50") int limit) {
        return notices.list(me.id(), unread, limit);
    }

    @PostMapping("/notifications/{id}/read")
    public ResponseEntity<Void> read(User me, @PathVariable long id) {
        notices.markRead(me.id(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/notifications/read-all")
    public ResponseEntity<Void> readAll(User me) {
        notices.markAllRead(me.id());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}
