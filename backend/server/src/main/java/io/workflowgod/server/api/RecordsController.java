package io.workflowgod.server.api;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.auth.Directory;
import io.workflowgod.server.cases.Views;
import io.workflowgod.server.records.Export;
import io.workflowgod.server.records.Retention;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Admins: export cases, and see or run the clean-up of old finished cases. */
@RestController
@RequestMapping("/api/admin")
public class RecordsController {

    private final Export export;
    private final Retention retention;
    private final Directory directory;

    public RecordsController(Export export, Retention retention, Directory directory) {
        this.export = export;
        this.retention = retention;
        this.directory = directory;
    }

    private static void admin(Directory.Person me) {
        if (me.role() != Directory.Role.admin) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins can export or remove records");
        }
    }

    /** Everything about one case as a JSON file. */
    @GetMapping("/cases/{id}/export")
    public ResponseEntity<Map<String, Object>> exportCase(Directory.Person me, @PathVariable UUID id) {
        admin(me);
        Map<String, Object> body = export.oneCase(id, me.asUser());
        Object number = ((Views.CaseView) body.get("case")).number();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"case-" + number + ".json\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    /** Cases as a CSV file for a spreadsheet, filtered by app, status and the day they started. */
    @GetMapping("/export/cases.csv")
    public void exportCases(Directory.Person me, @RequestParam(required = false) String app, @RequestParam(required = false) String status,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                            HttpServletResponse res) throws IOException {
        admin(me);
        if (status != null && !status.isBlank() && !Set.of("ACTIVE", "COMPLETED", "REJECTED", "CANCELLED").contains(status.toUpperCase())) {
            throw new EngineException(EngineException.Kind.INVALID, "Status is one of ACTIVE, COMPLETED, REJECTED, CANCELLED");
        }
        res.setContentType("text/csv; charset=utf-8");
        res.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cases" + (app == null || app.isBlank() ? "" : "-" + app.replaceAll("[^A-Za-z0-9_-]", "")) + ".csv\"");
        Writer w = new OutputStreamWriter(res.getOutputStream(), StandardCharsets.UTF_8);
        w.write('\uFEFF'); // so spreadsheet programs read the file as UTF-8
        export.casesCsv(w, app, status, from, to, me.asUser());
        w.flush();
    }

    public record HoldBody(boolean hold, String reason) {
    }

    /** Whether a case is on hold (kept from the retention clean-up) and why. */
    @GetMapping("/cases/{id}/hold")
    public Retention.Hold hold(Directory.Person me, @PathVariable UUID id) {
        admin(me);
        Retention.Hold h = retention.hold(id);
        if (h == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such case");
        }
        return h;
    }

    @PutMapping("/cases/{id}/hold")
    public Retention.Hold setHold(Directory.Person me, @PathVariable UUID id, @RequestBody HoldBody body) {
        admin(me);
        String label = retention.setHold(id, body.hold(), body.reason(), me.id());
        directory.log(me.id(), body.hold() ? "case.held" : "case.unheld", id.toString(), label + (body.hold() ? ": " + body.reason().strip() : ""));
        return retention.hold(id);
    }

    /** The retention setting and how many finished cases it would remove now. */
    @GetMapping("/retention")
    public Retention.Status retention(Directory.Person me) {
        admin(me);
        return retention.status();
    }

    /** Runs the clean-up now instead of waiting for the next scheduled run. Does nothing when retention is off. */
    @PostMapping("/retention/run")
    public Map<String, Integer> runRetention(Directory.Person me) {
        admin(me);
        return Map.of("removed", retention.run(me.id()));
    }
}
