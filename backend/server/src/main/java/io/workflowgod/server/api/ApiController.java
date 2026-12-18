package io.workflowgod.server.api;

import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.cases.Views;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The HTTP API the React client uses. Who you are comes from the X-User header: the MVP has no
 * passwords, you pick a sample person. Real sign-in replaces only this one header.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    private static final String USER = "X-User";

    private final CaseService cases;

    public ApiController(CaseService cases) {
        this.cases = cases;
    }

    @GetMapping("/people")
    public List<Views.Me> people() {
        return cases.people();
    }

    @GetMapping("/me")
    public Views.Me me(@RequestHeader(value = USER, required = false) String user) {
        return cases.me(cases.user(user));
    }

    @GetMapping("/app")
    public Views.AppInfoView app() {
        return cases.appInfo();
    }

    @GetMapping("/inbox")
    public List<Views.InboxView> inbox(@RequestHeader(value = USER, required = false) String user) {
        return cases.inbox(cases.user(user));
    }

    @GetMapping("/cases")
    public List<Views.CaseSummaryView> list(@RequestHeader(value = USER, required = false) String user) {
        return cases.cases(cases.user(user));
    }

    @PostMapping("/cases")
    public Views.CaseView start(@RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        return cases.caseView(cases.start(u), u);
    }

    @GetMapping("/cases/{id}")
    public Views.CaseView get(@PathVariable UUID id, @RequestHeader(value = USER, required = false) String user) {
        return cases.caseView(id, cases.user(user));
    }

    public record ReopenRequest(String step, String mode, Boolean keepAnswers, String reason) {
        Engine.ReopenMode modeOrDefault() {
            return "only_this".equalsIgnoreCase(mode) ? Engine.ReopenMode.ONLY_THIS : Engine.ReopenMode.FROM_HERE;
        }
    }

    @PostMapping("/cases/{id}/reopen/preview")
    public List<Views.StepView> reopenPreview(@PathVariable UUID id, @RequestBody ReopenRequest req, @RequestHeader(value = USER, required = false) String user) {
        return cases.reopenPreview(id, req.step(), req.modeOrDefault(), cases.user(user));
    }

    @PostMapping("/cases/{id}/reopen")
    public Views.CaseView reopen(@PathVariable UUID id, @RequestBody ReopenRequest req, @RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        cases.reopen(id, req.step(), req.modeOrDefault(), req.keepAnswers() == null || req.keepAnswers(), req.reason(), u);
        return cases.caseView(id, u);
    }

    @GetMapping("/runs/{runId}/form")
    public Views.FormView form(@PathVariable String runId, @RequestParam(defaultValue = "false") boolean edit,
                               @RequestHeader(value = USER, required = false) String user) {
        return cases.form(runId, cases.user(user), null, edit);
    }

    public record AnswersRequest(Map<String, Object> answers, String reason) {
    }

    /** The form again with unsaved answers applied, so visibility and required rules update as someone types. */
    @PostMapping("/runs/{runId}/form")
    public Views.FormView formWithDraft(@PathVariable String runId, @RequestParam(defaultValue = "false") boolean edit,
                                        @RequestBody AnswersRequest req,
                                        @RequestHeader(value = USER, required = false) String user) {
        return cases.form(runId, cases.user(user), req.answers() == null ? Map.of() : req.answers(), edit);
    }

    @PostMapping("/runs/{runId}/submit")
    public Views.CaseView submit(@PathVariable String runId, @RequestBody AnswersRequest req, @RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        return cases.caseView(cases.submit(runId, req.answers() == null ? Map.of() : req.answers(), u), u);
    }

    @PostMapping("/runs/{runId}/edit")
    public Views.CaseView edit(@PathVariable String runId, @RequestBody AnswersRequest req, @RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        return cases.caseView(cases.edit(runId, req.answers() == null ? Map.of() : req.answers(), req.reason(), u), u);
    }

    public record SendBackRequest(String to, String comment) {
    }

    @PostMapping("/runs/{runId}/return")
    public Views.CaseView sendBack(@PathVariable String runId, @RequestBody SendBackRequest req, @RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        return cases.caseView(cases.sendBack(runId, req.to(), req.comment(), u), u);
    }

    public record RejectRequest(String reason) {
    }

    @PostMapping("/runs/{runId}/reject")
    public Views.CaseView reject(@PathVariable String runId, @RequestBody RejectRequest req, @RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        return cases.caseView(cases.reject(runId, req.reason(), u), u);
    }

    @PostMapping(value = "/runs/{runId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Views.FileView upload(@PathVariable String runId, @RequestParam("file") MultipartFile file,
                                 @RequestHeader(value = USER, required = false) String user) throws IOException {
        return cases.attach(runId, file, cases.user(user));
    }

    /** Files are fetched with ?as=person because a plain link can't send a header. */
    @GetMapping("/files/{id}")
    public ResponseEntity<FileSystemResource> download(@PathVariable UUID id, @RequestParam("as") String user) {
        CaseService.FileDownload f = cases.download(id, cases.user(user));
        MediaType type = f.contentType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(f.contentType());
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.name(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(f.path()));
    }
}
