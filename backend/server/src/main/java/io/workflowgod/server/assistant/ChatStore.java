package io.workflowgod.server.assistant;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.load.Yaml;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Each admin's conversation with the assistant: the API messages, and a transcript for the chat panel. */
@Repository
public class ChatStore {

    /** One line in the chat panel. {@code actions} are the short tool summaries shown under an answer. */
    public record Entry(String role, String text, List<Action> actions) {
    }

    public record Action(String summary, boolean ok) {
    }

    public record Chat(List<BetaMessageParam> messages, List<Entry> transcript, String model) {
    }

    private static final ObjectMapper SDK = ObjectMappers.jsonMapper();
    private final JdbcTemplate jdbc;

    public ChatStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Chat> find(String userId) {
        return jdbc.query("select messages::text, transcript::text, model from assistant_chats where user_id = ?", rs -> {
            if (!rs.next()) {
                return Optional.empty();
            }
            try {
                List<BetaMessageParam> messages = new ArrayList<>();
                for (JsonNode n : SDK.readTree(rs.getString(1))) {
                    messages.add(SDK.treeToValue(n, BetaMessageParam.class));
                }
                List<Entry> transcript = Yaml.JSON.readValue(rs.getString(2), new TypeReference<List<Entry>>() { });
                return Optional.of(new Chat(messages, transcript, rs.getString(3)));
            } catch (Exception e) {
                throw new IllegalStateException("The saved conversation can't be read; clear it to start again", e);
            }
        }, userId);
    }

    public void save(String userId, Chat chat) {
        try {
            jdbc.update("""
                    insert into assistant_chats (user_id, messages, transcript, model, updated_at) values (?, ?::jsonb, ?::jsonb, ?, now())
                    on conflict (user_id) do update set messages = excluded.messages, transcript = excluded.transcript, model = excluded.model, updated_at = now()""",
                    userId, SDK.writeValueAsString(chat.messages()), Yaml.JSON.writeValueAsString(chat.transcript()), chat.model());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public void delete(String userId) {
        jdbc.update("delete from assistant_chats where user_id = ?", userId);
    }
}
