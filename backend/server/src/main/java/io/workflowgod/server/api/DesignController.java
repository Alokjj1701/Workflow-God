package io.workflowgod.server.api;

import io.workflowgod.core.engine.User;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.design.DesignService;
import io.workflowgod.server.design.DesignService.DesignFile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The workflow designer: read the app's files, keep a draft, check it, publish it. Admins only. */
@RestController
@RequestMapping("/api/design")
public class DesignController {

    private static final String USER = "X-User";

    public record DraftBody(List<DesignFile> files) {
    }

    public record PublishBody(List<DesignFile> files, boolean acceptFailingTests, String note) {
    }

    private final CaseService cases;
    private final DesignService design;

    public DesignController(CaseService cases, DesignService design) {
        this.cases = cases;
        this.design = design;
    }

    @GetMapping
    public DesignService.DesignView read(@RequestHeader(value = USER, required = false) String user) {
        design.requireAdmin(cases.user(user));
        return design.read();
    }

    @PostMapping("/check")
    public DesignService.CheckView check(@RequestHeader(value = USER, required = false) String user, @RequestBody DraftBody body) {
        User u = cases.user(user);
        design.requireAdmin(u);
        return design.check(body.files(), u);
    }

    public record SaveDraftBody(int baseVersion, int revision, List<DesignFile> files) {
    }

    /** The admin's unpublished draft, shared by the designer, the chat and Claude; empty when there is none. */
    @GetMapping("/draft")
    public ResponseEntity<DesignService.DraftView> draft(@RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        design.requireAdmin(u);
        DesignService.DraftView d = design.draft(u);
        return d == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(d);
    }

    @PutMapping("/draft")
    public DesignService.DraftView saveDraft(@RequestHeader(value = USER, required = false) String user, @RequestBody SaveDraftBody body) {
        User u = cases.user(user);
        design.requireAdmin(u);
        return design.saveDraft(u, body.baseVersion(), body.revision(), body.files(), "designer");
    }

    @DeleteMapping("/draft")
    public ResponseEntity<Void> discardDraft(@RequestHeader(value = USER, required = false) String user) {
        User u = cases.user(user);
        design.requireAdmin(u);
        design.discardDraft(u);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/publish")
    public DesignService.PublishView publish(@RequestHeader(value = USER, required = false) String user, @RequestBody PublishBody body) {
        User u = cases.user(user);
        design.requireAdmin(u);
        return design.publish(body.files(), body.acceptFailingTests(), body.note(), u);
    }
}
