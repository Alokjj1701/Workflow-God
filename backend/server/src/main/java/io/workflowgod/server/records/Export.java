package io.workflowgod.server.records;

import io.workflowgod.core.engine.User;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.cases.CaseRepository;
import io.workflowgod.server.cases.CaseService;
import io.workflowgod.server.cases.Comments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Takes records out of Workflow God: one case with everything about it (for an auditor or a person's
 * request for their data), or a spreadsheet of many cases. Admins only; each export is recorded in
 * admin History.
 */
@Service
public class Export {

    public static final int MAX_ROWS = 50_000;

    private final CaseService cases;
    private final Comments comments;
    private final CaseRepository repo;
    private final JdbcTemplate jdbc;
    private final Directory directory;

    public Export(CaseService cases, Comments comments, CaseRepository repo, JdbcTemplate jdbc, Directory directory) {
        this.cases = cases;
        this.comments = comments;
        this.repo = repo;
        this.jdbc = jdbc;
        this.directory = directory;
    }

    /** A case as the case page shows it to an admin, with its comments and sub-cases, ready to save as JSON. */
    public Map<String, Object> oneCase(UUID caseId, User admin) {
        Map<String, Object> out = new LinkedHashMap<>();
        var view = cases.caseView(caseId, admin);
        out.put("exportedAt", Instant.now());
        out.put("exportedBy", admin.name());
        out.put("case", view);
        out.put("comments", comments.list(caseId, admin));
        List<Map<String, Object>> subs = new ArrayList<>();
        for (CaseRepository.ChildRow c : repo.children(caseId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("number", c.number());
            m.put("title", c.title());
            m.put("status", c.status());
            subs.add(m);
        }
        out.put("subCases", subs);
        directory.log(admin.id(), "case.exported", caseId.toString(), "#" + view.number() + " " + view.title());
        return out;
    }

    /** Writes cases as CSV: one row per case, filtered by app, status and start date. Returns the row count. */
    public int casesCsv(Writer w, String app, String status, LocalDate from, LocalDate to, User admin) throws IOException {
        StringBuilder sql = new StringBuilder("""
                select c.number, c.app_key, c.app_version, c.title, c.status, c.started_by, c.created_at, c.updated_at, p.number,
                       (select count(*) from task_runs r where r.case_id = c.id and r.status = 'OPEN')
                from cases c left join cases p on p.id = c.parent_id where true""");
        List<Object> args = new ArrayList<>();
        if (app != null && !app.isBlank()) {
            sql.append(" and c.app_key = ?");
            args.add(app);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" and c.status = ?");
            args.add(status.toUpperCase());
        }
        if (from != null) {
            sql.append(" and c.created_at >= ?");
            args.add(Timestamp.valueOf(from.atStartOfDay()));
        }
        if (to != null) {
            sql.append(" and c.created_at < ?");
            args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
        }
        sql.append(" order by c.number limit ").append(MAX_ROWS);
        w.write("Case number,App,Version,Title,Status,Started by,Started at,Last change,Part of case,Open tasks\r\n");
        int[] n = {0};
        jdbc.query(sql.toString(), rs -> {
            try {
                String finished = rs.getTimestamp(8).toInstant().toString();
                w.write(String.join(",", String.valueOf(rs.getLong(1)), cell(rs.getString(2)), String.valueOf(rs.getInt(3)), cell(rs.getString(4)),
                        cell(rs.getString(5)), cell(directory.name(rs.getString(6))), rs.getTimestamp(7).toInstant().toString(), finished,
                        rs.getObject(9) == null ? "" : String.valueOf(rs.getLong(9)), String.valueOf(rs.getInt(10))));
                w.write("\r\n");
                n[0]++;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, args.toArray());
        directory.log(admin.id(), "cases.exported", app, n[0] + (n[0] == 1 ? " case" : " cases") + " exported as CSV"
                + (status == null || status.isBlank() ? "" : ", status " + status) + (from == null ? "" : ", from " + from) + (to == null ? "" : ", to " + to));
        return n[0];
    }

    /**
     * One CSV cell. Quoted when needed, and a leading = + - @ (or tab/return) gets an apostrophe so a
     * spreadsheet shows it as text instead of running it as a formula.
     */
    static String cell(String v) {
        if (v == null) {
            return "";
        }
        String s = v;
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
