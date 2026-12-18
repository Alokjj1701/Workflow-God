package io.workflowgod.server.design;

import com.fasterxml.jackson.core.type.TypeReference;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.server.design.DesignService.DesignFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Saved drafts, one per admin. Each save carries the revision it was based on, so a save made from
 * a stale copy (say the chat changed the draft a moment ago) is refused rather than overwriting it.
 */
@Repository
public class DraftStore {

    public record Draft(int baseVersion, int revision, List<DesignFile> files, String updatedVia, Instant updatedAt) {
    }

    private final JdbcTemplate jdbc;

    public DraftStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Draft> find(String userId) {
        return jdbc.query("select base_version, revision, files::text, updated_via, updated_at from design_drafts where user_id = ?",
                rs -> rs.next()
                        ? Optional.of(new Draft(rs.getInt(1), rs.getInt(2), fromJson(rs.getString(3)), rs.getString(4), rs.getTimestamp(5).toInstant()))
                        : Optional.empty(),
                userId);
    }

    /** Saves and returns the new revision. {@code expectedRevision} 0 means "there is no draft yet". */
    public synchronized int save(String userId, int baseVersion, int expectedRevision, List<DesignFile> files, String via) {
        int current = find(userId).map(Draft::revision).orElse(0);
        if (current != expectedRevision) {
            throw new EngineException(EngineException.Kind.CONFLICT, "The draft changed somewhere else (revision " + current + "). Reload it and try again");
        }
        int next = current + 1;
        jdbc.update("""
                insert into design_drafts (user_id, base_version, revision, files, updated_via, updated_at)
                values (?, ?, ?, ?::jsonb, ?, now())
                on conflict (user_id) do update set base_version = excluded.base_version, revision = excluded.revision,
                    files = excluded.files, updated_via = excluded.updated_via, updated_at = excluded.updated_at""",
                userId, baseVersion, next, json(files), via);
        return next;
    }

    public void delete(String userId) {
        jdbc.update("delete from design_drafts where user_id = ?", userId);
    }

    private static String json(List<DesignFile> files) {
        try {
            return Yaml.JSON.writeValueAsString(files);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<DesignFile> fromJson(String s) {
        try {
            return Yaml.JSON.readValue(s, new TypeReference<List<DesignFile>>() { });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
