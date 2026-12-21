package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.assistant.ApiKeyStore;
import io.workflowgod.server.assistant.ChatService;
import io.workflowgod.server.assistant.ChatStore;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.design.DesignService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** The in-app assistant: each admin's API key, their conversation, and the streaming chat. Admins only. */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {


    public record Status(boolean hasKey, String last4, Instant keyAddedAt, String model, List<String> models, boolean running) {
    }

    public record KeyBody(String apiKey) {
    }

    public record SendBody(String text, String model) {
    }

    public record ChatView(List<ChatStore.Entry> transcript, String model, boolean running) {
    }

    private final CaseService cases;
    private final DesignService design;
    private final ApiKeyStore keys;
    private final ChatService chat;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    private final io.workflowgod.server.auth.AdminHistory history;

    public AssistantController(CaseService cases, DesignService design, ApiKeyStore keys, ChatService chat, io.workflowgod.server.auth.AdminHistory history) {
        this.history = history;
        this.cases = cases;
        this.design = design;
        this.keys = keys;
        this.chat = chat;
    }

    private User admin(User u) {
        design.requireAdmin(u);
        return u;
    }

    @GetMapping("/status")
    public Status status(User me) {
        User u = admin(me);
        var info = keys.info(u.id());
        return new Status(info.isPresent(), info.map(ApiKeyStore.KeyInfo::last4).orElse(null), info.map(ApiKeyStore.KeyInfo::addedAt).orElse(null),
                chat.chat(u).model(), List.of("claude-opus-5-5", "claude-sonnet-5-5"), chat.isRunning(u));
    }

    /** Tests the key against the Claude API, then stores it encrypted. The key is never returned. */
    @PutMapping("/key")
    public Status saveKey(User me, @RequestBody KeyBody body) {
        User u = admin(me);
        String key = body.apiKey() == null ? "" : body.apiKey().strip();
        if (key.length() < 20 || key.contains(" ")) {
            throw new EngineException(EngineException.Kind.INVALID, "That doesn't look like a Claude API key");
        }
        String problem = ChatService.testKey(key);
        if (problem != null) {
            throw new EngineException(EngineException.Kind.INVALID, problem);
        }
        keys.save(u.id(), key);
        history.log(u.id(), "apikey.saved", u.id(), "ending " + key.substring(key.length() - 4));
        return status(me);
    }

    @DeleteMapping("/key")
    public ResponseEntity<Void> deleteKey(User me) {
        keys.delete(admin(me).id());
        history.log(me.id(), "apikey.removed", me.id(), null);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chat")
    public ChatView history(User me) {
        User u = admin(me);
        ChatStore.Chat c = chat.chat(u);
        return new ChatView(c.transcript(), c.model(), chat.isRunning(u));
    }

    @DeleteMapping("/chat")
    public ResponseEntity<Void> clear(User me) {
        chat.clear(admin(me));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/chat/stop")
    public ResponseEntity<Void> stop(User me) {
        chat.stop(admin(me));
        return ResponseEntity.noContent().build();
    }

    /**
     * Sends a message and streams the answer as server-sent events: text (a piece of Claude's reply),
     * action (a tool ran), done, error. If the browser goes away the run still finishes and is saved.
     */
    @PostMapping(value = "/chat", produces = "text/event-stream")
    public SseEmitter send(User me, @RequestBody SendBody body) {
        User u = admin(me);
        String text = body.text() == null ? "" : body.text().strip();
        if (text.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Write a message first");
        }
        if (text.length() > 20_000) {
            throw new EngineException(EngineException.Kind.INVALID, "That message is too long");
        }
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean gone = new AtomicBoolean(false);
        emitter.onCompletion(() -> gone.set(true));
        emitter.onTimeout(() -> gone.set(true));
        emitter.onError(e -> gone.set(true));
        workers.submit(() -> chat.send(u, text, body.model(), new ChatService.Listener() {
            private void emit(String name, Map<String, Object> data) {
                if (gone.get()) {
                    return;
                }
                try {
                    emitter.send(SseEmitter.event().name(name).data(data));
                } catch (IOException | IllegalStateException e) {
                    gone.set(true);
                }
            }

            @Override
            public void text(String delta) {
                emit("text", Map.of("t", delta));
            }

            @Override
            public void action(String summary, boolean ok, boolean changedDraft) {
                emit("action", Map.of("summary", summary, "ok", ok, "changed", changedDraft));
            }

            @Override
            public void done(String stopReason) {
                emit("done", Map.of("reason", stopReason));
                emitter.complete();
            }

            @Override
            public void error(String message) {
                emit("error", Map.of("message", message));
                emitter.complete();
            }
        }));
        return emitter;
    }
}
