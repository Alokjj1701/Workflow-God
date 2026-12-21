package io.workflowgod.server.api;

import io.workflowgod.core.engine.User;
import io.workflowgod.server.design.DesignService;
import io.workflowgod.server.design.DesignService.DesignFile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The workflow designer: read the app's files, keep a draft, check it, publish it. Admins only. */
@RestController
@RequestMapping("/api/design")
public class DesignController {


    public record DraftBody(List<DesignFile> files) {
    }

    public record PublishBody(List<DesignFile> files, boolean acceptFailingTests, String note) {
    }

    private final DesignService design;
    private final io.workflowgod.server.app.AppRegistry registry;

    public DesignController(DesignService design, io.workflowgod.server.app.AppRegistry registry) {
        this.design = design;
        this.registry = registry;
    }

    @GetMapping
    public DesignService.DesignView read(User me) {
        design.requireAdmin(me);
        return design.read(me);
    }

    public record AppChoice(String key, String name, boolean selected) {
    }

    /** The apps an admin can design, and which one the designer, chat and Claude are working on. */
    @GetMapping("/apps")
    public java.util.List<AppChoice> apps(User me) {
        design.requireAdmin(me);
        String current = design.app(me).key();
        return registry.slots().stream().map(s -> new AppChoice(s.key(), s.current().app().name(), s.key().equals(current))).toList();
    }

    public record SelectBody(String app) {
    }

    public record NewAppBody(String name, String description, String template, java.util.List<DesignService.DesignFile> files) {
    }

    /** What a new workflow can start from. */
    @GetMapping("/templates")
    public java.util.List<DesignService.Template> templates(User me) {
        return design.templates(me);
    }

    /** Makes a new workflow and switches the designer to it. */
    @PostMapping("/apps")
    public java.util.List<AppChoice> createApp(User me, @RequestBody NewAppBody body) {
        design.createApp(me, body.name(), body.description(), body.template(), body.files());
        return apps(me);
    }

    @PutMapping("/app")
    public java.util.List<AppChoice> select(User me, @RequestBody SelectBody body) {
        design.selectApp(me, body.app());
        return apps(me);
    }

    @PostMapping("/check")
    public DesignService.CheckView check(User me, @RequestBody DraftBody body) {
        User u = me;
        design.requireAdmin(u);
        return design.check(body.files(), u);
    }

    public record PreviewBody(List<DesignFile> files, String task) {
    }

    /** One step's form from the draft, as the person doing it will see it. */
    @PostMapping("/preview")
    public DesignService.PreviewView preview(User me, @RequestBody PreviewBody body) {
        design.requireAdmin(me);
        return design.preview(me, body.files(), body.task());
    }

    public record SaveDraftBody(int baseVersion, int revision, List<DesignFile> files) {
    }

    /** The admin's unpublished draft, shared by the designer, the chat and Claude; empty when there is none. */
    @GetMapping("/draft")
    public ResponseEntity<DesignService.DraftView> draft(User me) {
        User u = me;
        design.requireAdmin(u);
        DesignService.DraftView d = design.draft(u);
        return d == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(d);
    }

    @PutMapping("/draft")
    public DesignService.DraftView saveDraft(User me, @RequestBody SaveDraftBody body) {
        User u = me;
        design.requireAdmin(u);
        return design.saveDraft(u, body.baseVersion(), body.revision(), body.files(), "designer");
    }

    @DeleteMapping("/draft")
    public ResponseEntity<Void> discardDraft(User me) {
        User u = me;
        design.requireAdmin(u);
        design.discardDraft(u);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/publish")
    public DesignService.PublishView publish(User me, @RequestBody PublishBody body) {
        User u = me;
        design.requireAdmin(u);
        return design.publish(body.files(), body.acceptFailingTests(), body.note(), u);
    }
}
