package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.app.Workflows;
import io.workflowgod.server.auth.Directory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Admins: every workflow in one list, with its category, owner and whether new cases are paused. */
@RestController
@RequestMapping("/api/admin/workflows")
public class WorkflowsController {

    /** Any field left out stays as it is. An empty category or owner removes it. */
    public record SettingsBody(String category, String owner, Boolean paused, Boolean retired) {
    }

    private final Workflows workflows;
    private final Directory directory;
    private final io.workflowgod.server.design.DesignService design;

    public WorkflowsController(Workflows workflows, Directory directory, io.workflowgod.server.design.DesignService design) {
        this.workflows = workflows;
        this.directory = directory;
        this.design = design;
    }

    private static void admin(Directory.Person me) {
        if (me.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can look after workflows");
        }
    }

    @GetMapping
    public Map<String, List<Workflows.Summary>> list(Directory.Person me) {
        admin(me);
        return Map.of("workflows", workflows.list());
    }

    /** The workflow as one file to bring into another server. Logged in History. */
    @GetMapping("/{key}/export")
    public org.springframework.http.ResponseEntity<io.workflowgod.server.design.DesignService.WorkflowFile> export(Directory.Person me, @PathVariable String key) {
        admin(me);
        var file = design.export(me.asUser(), key);
        directory.log(me.id(), "app.exported", key, file.name() + " version " + file.version());
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"" + file.key().replace('_', '-') + ".workflow.json\"")
                .body(file);
    }

    @PutMapping("/{key}")
    public Map<String, List<Workflows.Summary>> update(Directory.Person me, @PathVariable String key, @RequestBody SettingsBody body) {
        admin(me);
        String line = workflows.update(key, body.category(), body.owner(), body.paused(), body.retired(), me.id());
        directory.log(me.id(), "app.settings", key, line);
        return Map.of("workflows", workflows.list());
    }
}
