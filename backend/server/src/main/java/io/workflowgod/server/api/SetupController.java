package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.setup.SetupChecklist;
import io.workflowgod.server.setup.Workspace;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admins: the first-time set-up checklist and the workspace's name. */
@RestController
@RequestMapping("/api/admin/setup")
public class SetupController {

    /** Either field may be left out. */
    public record SetupBody(String workspace, Boolean hidden) {
    }

    private final SetupChecklist checklist;
    private final Workspace workspace;
    private final Directory directory;

    public SetupController(SetupChecklist checklist, Workspace workspace, Directory directory) {
        this.checklist = checklist;
        this.workspace = workspace;
        this.directory = directory;
    }

    private static void admin(Directory.Person me) {
        if (me.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can set up the workspace");
        }
    }

    @GetMapping
    public SetupChecklist.Status status(Directory.Person me) {
        admin(me);
        return checklist.status(me);
    }

    @PutMapping
    public SetupChecklist.Status update(Directory.Person me, @RequestBody SetupBody body) {
        admin(me);
        if (body.workspace() != null) {
            String before = workspace.name();
            workspace.setName(body.workspace(), me.id());
            directory.log(me.id(), "workspace.named", null, (before == null ? "" : before + " → ") + workspace.name());
        }
        if (body.hidden() != null) {
            workspace.setSetupHidden(body.hidden(), me.id());
        }
        return checklist.status(me);
    }
}
