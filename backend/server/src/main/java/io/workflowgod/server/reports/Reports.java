package io.workflowgod.server.reports;

import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.server.WgProperties;
import io.workflowgod.server.app.AppRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Figures for the reports screen, per app: cases running, finished and rejected, how long cases
 * take, where open work is waiting (by task and by team), what is overdue, and cases started and
 * finished each week. Everything is read straight from the cases and task tables.
 */
@Service
public class Reports {

    public record Totals(int running, int completed, int rejected, int startedLast30, int completedLast30, Double medianDays, int openTasks, int overdueTasks) {
    }

    public record TaskLoad(String taskKey, Integer number, String title, int open, int overdue, Double oldestDays, Double averageHours) {
    }

    public record TeamLoad(String team, int open, int overdue, int waiting) {
    }

    public record Week(LocalDate weekOf, int started, int completed) {
    }

    public record Report(String appKey, String appName, Totals totals, List<TaskLoad> tasks, List<TeamLoad> teams, List<Week> weeks, Instant at) {
    }

    private final JdbcTemplate jdbc;
    private final AppRegistry apps;
    private final WgProperties props;

    public Reports(JdbcTemplate jdbc, AppRegistry apps, WgProperties props) {
        this.jdbc = jdbc;
        this.apps = apps;
        this.props = props;
    }

    public Report report(String appKey) {
        AppRegistry.Slot slot = appKey == null || appKey.isBlank() ? apps.first() : apps.slot(appKey);
        String key = slot.key();
        AppDefinition app = slot.current();
        Instant now = Instant.now();
        Timestamp since30 = Timestamp.from(now.minusSeconds(30L * 86400));

        Map<String, Object> c = jdbc.queryForMap("""
                select count(*) filter (where status = 'ACTIVE') running,
                       count(*) filter (where status = 'COMPLETED') completed,
                       count(*) filter (where status = 'REJECTED') rejected,
                       count(*) filter (where created_at >= ?) started30,
                       count(*) filter (where status = 'COMPLETED' and updated_at >= ?) completed30,
                       percentile_cont(0.5) within group (order by extract(epoch from (updated_at - created_at)) / 86400.0)
                           filter (where status = 'COMPLETED') median_days
                from cases where app_key = ? and parent_id is null""", since30, since30, key);
        Map<String, Object> t = jdbc.queryForMap("""
                select count(*) open, count(*) filter (where r.due_at < now()) overdue
                from task_runs r join cases c on c.id = r.case_id where c.app_key = ? and r.status = 'OPEN'""", key);
        Totals totals = new Totals(i(c.get("running")), i(c.get("completed")), i(c.get("rejected")), i(c.get("started30")), i(c.get("completed30")),
                d(c.get("median_days")), i(t.get("open")), i(t.get("overdue")));

        Map<String, double[]> avg = new LinkedHashMap<>();
        jdbc.query("""
                select r.task_key, avg(extract(epoch from (r.closed_at - r.opened_at)) / 3600.0)
                from task_runs r join cases c on c.id = r.case_id
                where c.app_key = ? and r.status = 'SUBMITTED' and r.closed_at >= ? group by r.task_key""",
                rs -> {
                    avg.put(rs.getString(1), new double[]{rs.getDouble(2)});
                }, key, since30);
        List<TaskLoad> tasks = new ArrayList<>();
        jdbc.query("""
                select r.task_key, count(*), count(*) filter (where r.due_at < now()),
                       max(extract(epoch from (now() - r.opened_at)) / 86400.0)
                from task_runs r join cases c on c.id = r.case_id
                where c.app_key = ? and r.status = 'OPEN' group by r.task_key order by count(*) desc, r.task_key limit 15""",
                rs -> {
                    String k = rs.getString(1);
                    TaskDef td = app.task(k);
                    tasks.add(new TaskLoad(k, td == null ? null : td.number(), td == null ? k : td.title(), rs.getInt(2), rs.getInt(3),
                            round(rs.getDouble(4)), avg.containsKey(k) ? round(avg.get(k)[0]) : null));
                }, key);

        List<TeamLoad> teams = jdbc.query("""
                select coalesce(r.assigned_group, 'Named people'), count(*), count(*) filter (where r.due_at < now()),
                       count(*) filter (where r.claimed_by is null and r.assigned_user is null)
                from task_runs r join cases c on c.id = r.case_id
                where c.app_key = ? and r.status = 'OPEN' group by 1 order by 2 desc limit 15""",
                (rs, n) -> new TeamLoad(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)), key);

        LocalDate thisWeek = LocalDate.now(props.zone()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = thisWeek.minusWeeks(7);
        Map<LocalDate, int[]> byWeek = new LinkedHashMap<>();
        for (int w = 0; w < 8; w++) {
            byWeek.put(first.plusWeeks(w), new int[2]);
        }
        String zone = props.zone().getId();
        jdbc.query("""
                select date_trunc('week', created_at at time zone ?)::date, count(*) from cases
                where app_key = ? and parent_id is null and created_at >= ? group by 1""",
                rs -> {
                    int[] v = byWeek.get(rs.getDate(1).toLocalDate());
                    if (v != null) {
                        v[0] = rs.getInt(2);
                    }
                }, zone, key, Timestamp.from(first.atStartOfDay(props.zone()).toInstant()));
        jdbc.query("""
                select date_trunc('week', updated_at at time zone ?)::date, count(*) from cases
                where app_key = ? and parent_id is null and status = 'COMPLETED' and updated_at >= ? group by 1""",
                rs -> {
                    int[] v = byWeek.get(rs.getDate(1).toLocalDate());
                    if (v != null) {
                        v[1] = rs.getInt(2);
                    }
                }, zone, key, Timestamp.from(first.atStartOfDay(props.zone()).toInstant()));
        List<Week> weeks = byWeek.entrySet().stream().map(e -> new Week(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();

        return new Report(key, app.app().name(), totals, tasks, teams, weeks, now);
    }

    private static int i(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    private static Double d(Object o) {
        return o == null ? null : round(((Number) o).doubleValue());
    }

    private static Double round(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
