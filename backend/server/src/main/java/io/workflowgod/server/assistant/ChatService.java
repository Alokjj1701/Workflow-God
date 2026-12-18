package io.workflowgod.server.assistant;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.OverloadedException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.server.assistant.ChatStore.Action;
import io.workflowgod.server.assistant.ChatStore.Chat;
import io.workflowgod.server.assistant.ChatStore.Entry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The in-app assistant: a tool-use loop on the Claude Messages API, run with the admin's own key.
 * Claude's text streams to the chat panel as it's written; tool calls edit the admin's draft through
 * {@link DesignTools}. The conversation is saved after every step, so a reload or a lost connection
 * keeps what happened.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    public static final String DEFAULT_MODEL = "claude-opus-5-5";
    public static final Set<String> MODELS = Set.of("claude-opus-5-5", "claude-sonnet-5-5");
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    /** A generous ceiling on tool rounds for one message, so a confused run can't loop forever. */
    private static final int MAX_ROUNDS = 40;

    /** Receives what happens during a run; the controller turns these into server-sent events. */
    public interface Listener {
        void text(String delta);

        void action(String summary, boolean ok, boolean changedDraft);

        void done(String stopReason);

        void error(String message);
    }

    private final DesignTools tools;
    private final ChatStore store;
    private final ApiKeyStore keys;
    private final String systemPrompt;
    private final List<BetaTool> toolDefs;
    private final Map<String, AtomicBoolean> running = new ConcurrentHashMap<>();

    public ChatService(DesignTools tools, ChatStore store, ApiKeyStore keys) {
        this.tools = tools;
        this.store = store;
        this.keys = keys;
        try {
            this.systemPrompt = new ClassPathResource("assistant/system-prompt.md").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.toolDefs = DesignTools.SPECS.stream().map(ChatService::toolDef).toList();
    }

    @SuppressWarnings("unchecked")
    private static BetaTool toolDef(DesignTools.Spec s) {
        BetaTool.InputSchema.Properties.Builder props = BetaTool.InputSchema.Properties.builder();
        ((Map<String, Object>) s.schema().get("properties")).forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        return BetaTool.builder()
                .name(s.name())
                .description(s.description())
                .inputSchema(BetaTool.InputSchema.builder()
                        .properties(props.build())
                        .required((List<String>) s.schema().get("required"))
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build())
                // tool inputs can carry whole files; stream them as they're written (inputs are validated in DesignTools)
                .eagerInputStreaming(true)
                .build();
    }

    public boolean isRunning(User user) {
        AtomicBoolean r = running.get(user.id());
        return r != null && !r.get();
    }

    public void stop(User user) {
        AtomicBoolean r = running.get(user.id());
        if (r != null) {
            r.set(true);
        }
    }

    public Chat chat(User user) {
        return store.find(user.id()).orElse(new Chat(List.of(), List.of(), DEFAULT_MODEL));
    }

    public void clear(User user) {
        if (isRunning(user)) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Wait for the current answer to finish, or stop it first");
        }
        store.delete(user.id());
    }

    /** Runs one message to the end. Called on a worker thread; reports through {@code out}. */
    public void send(User user, String text, String requestedModel, Listener out) {
        String model = MODELS.contains(requestedModel) ? requestedModel : DEFAULT_MODEL;
        String apiKey;
        try {
            apiKey = keys.reveal(user.id()).orElse(null);
        } catch (RuntimeException e) {
            out.error("Your saved API key can't be read any more (the server's secret key changed). Add it again under Claude settings.");
            return;
        }
        if (apiKey == null) {
            out.error("Add your Claude API key first.");
            return;
        }
        AtomicBoolean cancelled = new AtomicBoolean(false);
        if (running.putIfAbsent(user.id(), cancelled) != null) {
            out.error("Claude is still answering your last message.");
            return;
        }
        Chat saved = null;
        boolean answered = false;
        try {
            saved = chat(user);
            List<BetaMessageParam> messages = new ArrayList<>(saved.messages());
            List<Entry> transcript = new ArrayList<>(saved.transcript());
            messages.add(BetaMessageParam.ofUser(text));
            transcript.add(new Entry("user", text, List.of()));
            StringBuilder answer = new StringBuilder();
            List<Action> actions = new ArrayList<>();
            transcript.add(new Entry("assistant", "", actions));
            store.save(user.id(), new Chat(messages, transcript, model));

            AnthropicClient client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofMinutes(10)).build();
            String stopReason = "end_turn";
            for (int round = 0; round < MAX_ROUNDS; round++) {
                if (cancelled.get()) {
                    stopReason = "stopped";
                    break;
                }
                BetaMessage msg = stream(client, params(model, user, messages), out, answer, cancelled);
                messages.add(msg.toParam());
                answered = true;
                BetaStopReason stop = msg.stopReason().orElse(BetaStopReason.END_TURN);
                List<BetaToolUseBlock> uses = msg.content().stream().flatMap(b -> b.toolUse().stream()).toList();
                transcript.set(transcript.size() - 1, new Entry("assistant", answer.toString(), List.copyOf(actions)));

                if (stop.equals(BetaStopReason.REFUSAL)) {
                    // never run tools from a declined turn
                    stopReason = "refusal";
                    out.error("Claude declined to continue with this request.");
                    break;
                }
                if (stop.equals(BetaStopReason.PAUSE_TURN)) {
                    store.save(user.id(), new Chat(messages, transcript, model));
                    continue;
                }
                if (uses.isEmpty()) {
                    stopReason = stop.equals(BetaStopReason.MAX_TOKENS) ? "max_tokens" : "end_turn";
                    break;
                }
                List<BetaContentBlockParam> results = new ArrayList<>();
                for (BetaToolUseBlock use : uses) {
                    DesignTools.Result r;
                    if (stop.equals(BetaStopReason.MAX_TOKENS)) {
                        // the input was cut off mid-way; don't act on a partial edit
                        r = new DesignTools.Result("Your tool input was cut off before it was complete, so nothing was done. Make the change in smaller pieces.",
                                true, "A change was too long and was skipped", false);
                    } else if (cancelled.get()) {
                        r = new DesignTools.Result("The admin stopped this run before the tool ran.", true, "Stopped", false);
                    } else {
                        r = runTool(user, use);
                    }
                    actions.add(new Action(r.summary(), !r.error()));
                    out.action(r.summary(), !r.error(), r.changedDraft());
                    results.add(BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                            .toolUseId(use.id()).content(r.text()).isError(r.error()).build()));
                }
                messages.add(BetaMessageParam.ofUserOfContentBlockParams(results));
                transcript.set(transcript.size() - 1, new Entry("assistant", answer.toString(), List.copyOf(actions)));
                store.save(user.id(), new Chat(messages, transcript, model));
                if (round == MAX_ROUNDS - 1) {
                    stopReason = "too_many_steps";
                    out.error("Claude took too many steps on this message and was stopped. Ask it to continue if needed.");
                }
            }
            if (answer.isEmpty() && "stopped".equals(stopReason)) {
                answer.append("(Stopped.)");
            }
            transcript.set(transcript.size() - 1, new Entry("assistant", answer.toString(), List.copyOf(actions)));
            store.save(user.id(), new Chat(messages, transcript, model));
            out.done(stopReason);
        } catch (UnauthorizedException e) {
            out.error("Your API key was not accepted. Check it under Claude settings.");
        } catch (PermissionDeniedException e) {
            out.error("Your API key isn't allowed to use " + model + ".");
        } catch (RateLimitException e) {
            out.error("Your API key has hit its rate limit. Wait a moment and try again.");
        } catch (OverloadedException e) {
            out.error("Claude is busy right now. Try again in a moment.");
        } catch (AnthropicServiceException e) {
            log.warn("Claude API error for {}: {}", user.id(), e.getMessage());
            out.error("The Claude API returned an error (" + e.statusCode() + "). Try again.");
        } catch (AnthropicIoException e) {
            out.error("Couldn't reach the Claude API. Check this server's internet connection.");
        } catch (Cancelled e) {
            out.done("stopped");
        } catch (RuntimeException e) {
            log.error("Assistant run failed for {}", user.id(), e);
            out.error("Something went wrong: " + e.getMessage());
        } finally {
            // Nothing came back for this message (bad key, no connection...): don't keep a question with no answer,
            // so retrying starts clean.
            if (!answered && saved != null) {
                if (saved.messages().isEmpty()) {
                    store.delete(user.id());
                } else {
                    store.save(user.id(), saved);
                }
            }
            running.remove(user.id());
        }
    }

    private MessageCreateParams params(String model, User user, List<BetaMessageParam> messages) {
        MessageCreateParams.Builder b = MessageCreateParams.builder();
        toolDefs.forEach(b::addTool);
        return b
                .model(model)
                .maxTokens(64000L)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.HIGH).build())
                // the instructions never change, so they and the tools are cached; who's asking comes after
                .systemOfBetaTextBlockParams(List.of(
                        BetaTextBlockParam.builder().text(systemPrompt).cacheControl(BetaCacheControlEphemeral.builder().build()).build(),
                        BetaTextBlockParam.builder().text("You are talking to " + user.name() + " (id " + user.id() + ").").build()))
                .messages(messages)
                // cache the conversation so far, so each round only pays for what's new
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                // if one model declines, the API retries on a suitable fallback model in the same call
                .addBeta(FALLBACK_BETA)
                .fallbacksDefault()
                .build();
    }

    private static final class Cancelled extends RuntimeException {
    }

    private BetaMessage stream(AnthropicClient client, MessageCreateParams params, Listener out, StringBuilder answer, AtomicBoolean cancelled) {
        BetaMessageAccumulator acc = BetaMessageAccumulator.create();
        try (StreamResponse<BetaRawMessageStreamEvent> s = client.beta().messages().createStreaming(params)) {
            s.stream().forEach(ev -> {
                if (cancelled.get()) {
                    throw new Cancelled();
                }
                acc.accumulate(ev);
                ev.contentBlockDelta().flatMap(d -> d.delta().text()).ifPresent(t -> {
                    answer.append(t.text());
                    out.text(t.text());
                });
            });
        }
        return acc.message();
    }

    private DesignTools.Result runTool(User user, BetaToolUseBlock use) {
        JsonNode input;
        try {
            input = use._input().convert(JsonNode.class);
        } catch (RuntimeException e) {
            return new DesignTools.Result("{\"INVALID_JSON\": " + JsonValue.from(String.valueOf(use._input())) + "}", true, "Unreadable tool input", false);
        }
        if (input == null || !input.isObject()) {
            return new DesignTools.Result("Tool input must be a JSON object.", true, "Unreadable tool input", false);
        }
        return tools.run(user, use.name(), input, "chat");
    }

    /** Asks the API about the default model with this key: proves the key works without spending tokens. */
    public static String testKey(String apiKey) {
        AnthropicClient client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofSeconds(20)).build();
        try {
            client.models().retrieve(DEFAULT_MODEL);
            return null;
        } catch (UnauthorizedException e) {
            return "That key was not accepted by the Claude API.";
        } catch (PermissionDeniedException e) {
            return "That key works but can't use " + DEFAULT_MODEL + ".";
        } catch (AnthropicServiceException e) {
            return "The Claude API returned an error (" + e.statusCode() + ").";
        } catch (AnthropicIoException e) {
            return "Couldn't reach the Claude API from this server.";
        }
    }

    static Map<String, Object> event(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
