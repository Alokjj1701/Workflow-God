package io.workflowgod.server.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Out-of-office periods: from and to which day someone is away, and who gets their tasks meanwhile. */
@Repository
public class Away {

    public record Period(long id, String userId, String delegateId, LocalDate startsOn, LocalDate endsOn, String note, boolean applied) {
        public boolean covers(LocalDate day) {
            return !day.isBefore(startsOn) && !day.isAfter(endsOn);
        }
    }

    private final JdbcTemplate jdbc;

    public Away(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String SELECT = "select id, user_id, delegate_id, starts_on, ends_on, note, applied_at is not null from away_periods ";

    private static Period row(ResultSet rs) throws SQLException {
        return new Period(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getDate(5).toLocalDate(),
                rs.getString(6), rs.getBoolean(7));
    }

    /** The period someone is away on that day, if any. */
    public Optional<Period> on(String userId, LocalDate day) {
        return jdbc.query(SELECT + "where user_id = ? and cancelled_at is null and starts_on <= ? and ends_on >= ? order by id desc limit 1",
                (rs, i) -> row(rs), userId, Date.valueOf(day), Date.valueOf(day)).stream().findFirst();
    }

    /** Someone's current or coming period (only one is kept at a time). */
    public Optional<Period> currentOrNext(String userId, LocalDate today) {
        return jdbc.query(SELECT + "where user_id = ? and cancelled_at is null and ends_on >= ? order by starts_on limit 1",
                (rs, i) -> row(rs), userId, Date.valueOf(today)).stream().findFirst();
    }

    /** Replaces someone's current or coming period with a new one. */
    public Period set(String userId, String delegateId, LocalDate from, LocalDate to, String note, String by, LocalDate today) {
        cancel(userId, today);
        Long id = jdbc.queryForObject("insert into away_periods (user_id, delegate_id, starts_on, ends_on, note, created_by) values (?, ?, ?, ?, ?, ?) returning id",
                Long.class, userId, delegateId, Date.valueOf(from), Date.valueOf(to), note, by);
        return new Period(id, userId, delegateId, from, to, note, false);
    }

    public boolean cancel(String userId, LocalDate today) {
        return jdbc.update("update away_periods set cancelled_at = now() where user_id = ? and cancelled_at is null and ends_on >= ?",
                userId, Date.valueOf(today)) > 0;
    }

    /** Periods that have started but whose open tasks haven't been handed over yet. */
    public List<Period> startedNotApplied(LocalDate today) {
        return jdbc.query(SELECT + "where cancelled_at is null and applied_at is null and starts_on <= ? and ends_on >= ?",
                (rs, i) -> row(rs), Date.valueOf(today), Date.valueOf(today));
    }

    public void markApplied(long id) {
        jdbc.update("update away_periods set applied_at = now() where id = ?", id);
    }

    /** Open task runs that are with this person: addressed to them, or taken by them. */
    public List<String[]> openRunsWith(String userId) {
        return jdbc.query("select r.id, r.case_id::text from task_runs r where r.status = 'OPEN' and (r.assigned_user = ? or r.claimed_by = ?)",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, userId, userId);
    }
}
