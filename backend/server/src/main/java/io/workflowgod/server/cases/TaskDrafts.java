package io.workflowgod.server.cases;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.ResolvedForm;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Answers typed into a task but not sent yet, kept on the server as the person types so a long form
 * isn't lost to a closed tab or a dropped connection. Only the person who typed them sees them, only
 * while they can still work the task, and only for fields they can fill in. Sending the task (or sending
 * it back, or rejecting it) clears them for everyone.
 */
@Service
public class TaskDrafts {

    /** Bigger than any real form's answers, small enough that a draft can't become a file store. */
    public static final int MAX_BYTES = 512 * 1024;

    public record Draft(Map<String, Object> answers, Instant savedAt) {
    }

    private final JdbcTemplate jdbc;
    private final CaseService cases;
    private final ObjectMapper json;

    public TaskDrafts(JdbcTemplate jdbc, CaseService cases, ObjectMapper json) {
        this.jdbc = jdbc;
        this.cases = cases;
        this.json = json;
    }

    /** This person's unsent answers for the task, or null when there are none or they can no longer work it. */
    public Draft get(String runId, User user) {
        Set<String> fields = fillable(runId, user);
        if (fields == null) {
            discard(runId, user);
            return null;
        }
        return jdbc.query("select answers::text, updated_at from task_drafts where run_id = ? and user_id = ?",
                rs -> rs.next() ? new Draft(only(read(rs.getString(1)), fields), rs.getTimestamp(2).toInstant()) : null, runId, user.id());
    }

    public Draft save(String runId, User user, Map<String, Object> answers) {
        Set<String> fields = fillable(runId, user);
        if (fields == null) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This task isn't yours to work on any more, so its answers can't be kept");
        }
        Map<String, Object> keep = only(answers == null ? Map.of() : answers, fields);
        String body = write(keep);
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new EngineException(EngineException.Kind.INVALID, "These answers are too long to keep as a draft; send the task or shorten them");
        }
        Instant at = jdbc.queryForObject("""
                insert into task_drafts (run_id, user_id, answers, updated_at) values (?, ?, cast(? as jsonb), now())
                on conflict (run_id, user_id) do update set answers = excluded.answers, updated_at = now()
                returning updated_at""", (rs, i) -> rs.getTimestamp(1).toInstant(), runId, user.id(), body);
        return new Draft(keep, at);
    }

    public void discard(String runId, User user) {
        jdbc.update("delete from task_drafts where run_id = ? and user_id = ?", runId, user.id());
    }

    /** Once the task has been sent on, nobody's unsent answers for it mean anything. */
    public void clear(String runId) {
        jdbc.update("delete from task_drafts where run_id = ?", runId);
    }

    /** The keys of the fields this person can fill in now, or null when they can't work the task. */
    private Set<String> fillable(String runId, User user) {
        Views.FormView form = cases.form(runId, user, null, false);
        if (!form.canWork() || !"OPEN".equals(form.status())) {
            return null;
        }
        return form.sections().stream().flatMap(s -> s.fields().stream()).filter(ResolvedForm.Field::editable)
                .map(ResolvedForm.Field::key).collect(Collectors.toSet());
    }

    private static Map<String, Object> only(Map<String, Object> answers, Set<String> keys) {
        Map<String, Object> out = new LinkedHashMap<>();
        answers.forEach((k, v) -> {
            if (keys.contains(k)) {
                out.put(k, v);
            }
        });
        return out;
    }

    private Map<String, Object> read(String text) {
        try {
            return json.readValue(text, new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private String write(Map<String, Object> value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new EngineException(EngineException.Kind.INVALID, "These answers can't be kept as a draft");
        }
    }
}
