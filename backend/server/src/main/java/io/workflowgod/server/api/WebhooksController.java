package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.notify.Webhooks;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Admins: webhooks that tell other systems when cases and tasks change. */
@RestController
@RequestMapping("/api/admin/webhooks")
public class WebhooksController {

    public record HookBody(String name, String url, List<String> events, String app) {
    }

    public record ActiveBody(boolean active) {
    }

    public record HookView(Webhooks.Hook hook, String createdBy, List<Webhooks.Delivery> recent) {
    }

    private final Webhooks webhooks;
    private final Directory directory;

    public WebhooksController(Webhooks webhooks, Directory directory) {
        this.webhooks = webhooks;
        this.directory = directory;
    }

    private static void admin(Directory.Person me) {
        if (me.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can look after webhooks");
        }
    }

    @GetMapping
    public Map<String, Object> list(Directory.Person me) {
        admin(me);
        List<HookView> hooks = webhooks.list().stream().map(h -> new HookView(h, directory.name(h.createdBy()), webhooks.deliveries(h.id(), 10))).toList();
        return Map.of("hooks", hooks, "events", Webhooks.EVENTS);
    }

    /** Adds a webhook. The signing secret is in this answer only. */
    @PostMapping
    public Webhooks.Created create(Directory.Person me, @RequestBody HookBody body) {
        admin(me);
        Webhooks.Created c = webhooks.create(body.name(), body.url(), body.events(), body.app(), me.id());
        directory.log(me.id(), "webhook.created", null, c.hook().name() + " → " + c.hook().url() + " (" + String.join(", ", c.hook().events()) + ")");
        return c;
    }

    @PutMapping("/{id}/active")
    public void active(Directory.Person me, @PathVariable long id, @RequestBody ActiveBody body) {
        admin(me);
        String name = webhooks.setActive(id, body.active());
        directory.log(me.id(), "webhook.changed", null, name + (body.active() ? " switched on" : " switched off"));
    }

    @DeleteMapping("/{id}")
    public void delete(Directory.Person me, @PathVariable long id) {
        admin(me);
        directory.log(me.id(), "webhook.removed", null, webhooks.delete(id));
    }

    /** Sends a test message, to check the other system receives it. */
    @PostMapping("/{id}/test")
    public Map<String, UUID> test(Directory.Person me, @PathVariable long id) {
        admin(me);
        return Map.of("delivery", webhooks.ping(id, me.asUser()));
    }

    @GetMapping("/{id}/deliveries")
    public List<Webhooks.Delivery> deliveries(Directory.Person me, @PathVariable long id) {
        admin(me);
        return webhooks.deliveries(id, 50);
    }
}
