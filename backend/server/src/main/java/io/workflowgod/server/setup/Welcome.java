package io.workflowgod.server.setup;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Whether someone has seen the first-time welcome, so it shows once. */
@Repository
public class Welcome {

    private final JdbcTemplate jdbc;

    public Welcome(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean seen(String userId) {
        return Boolean.TRUE.equals(jdbc.query("select welcomed_at is not null from users where id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : Boolean.TRUE, userId));
    }

    public void markSeen(String userId) {
        jdbc.update("update users set welcomed_at = coalesce(welcomed_at, now()) where id = ?", userId);
    }

    /** Shows it again next time, for someone who wants the tour again. */
    public void reset(String userId) {
        jdbc.update("update users set welcomed_at = null where id = ?", userId);
    }
}
