package io.workflowgod.server.notify;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.engine.CaseFlow;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.model.TaskDef;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.SecretBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tells other systems when cases and tasks change, by POSTing a small JSON message to a URL an admin
 * set up. Each message names the event, the case and the task, never the answers on a form: a system
 * that needs those reads them with an access token. Messages are signed (header {@code X-WG-Signature:
 * sha256=HMAC(secret, timestamp + "." + body)}) so the receiver can tell they came from this server.
 * Failed deliveries are tried again, waiting longer each time, for about four hours.
 */
@Service
public class Webhooks {

    private static final Logger log = LoggerFactory.getLogger(Webhooks.class);
    public static final List<String> EVENTS = List.of("case.started", "task.opened", "task.submitted", "task.returned", "task.assigned",
            "task.escalated", "case.completed", "case.rejected", "case.reopened");
    static final int MAX_ATTEMPTS = 8;
    private static final String PURPOSE = "webhook";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Hook(long id, String name, String url, List<String> events, String appKey, boolean active, String createdBy, Instant createdAt) {
    }

    public record Created(Hook hook, String secret) {
    }

    public record Delivery(UUID id, String event, String status, int attempts, Integer lastStatus, String lastError, Instant createdAt, Instant sentAt) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SecretBox box;
    private final AppRegistry apps;
    private final WebhookProperties settings;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public Webhooks(JdbcTemplate jdbc, TransactionTemplate tx, SecretBox box, AppRegistry apps, WebhookProperties settings, ObjectMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.box = box;
        this.apps = apps;
        this.settings = settings;
        this.json = json;
    }

    // ---------------------------------------------------------------- set-up

    public Created create(String name, String url, List<String> events, String appKey, String createdBy) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 80) {
            throw new EngineException(EngineException.Kind.INVALID, "Name the webhook after the system it tells (up to 80 characters)", Map.of("name", "Required"));
        }
        URI uri = checkUrl(url);
        Set<String> ev = new LinkedHashSet<>();
        for (String e : events == null ? List.<String>of() : events) {
            if (!EVENTS.contains(e)) {
                throw new EngineException(EngineException.Kind.INVALID, "Events are " + String.join(", ", EVENTS), Map.of("events", "Unknown: " + e));
            }
            ev.add(e);
        }
        if (ev.isEmpty()) {
            throw new EngineException(EngineException.Kind.INVALID, "Pick at least one event", Map.of("events", "Required"));
        }
        String app = appKey == null || appKey.isBlank() ? null : appKey.strip();
        if (app != null && apps.slots().stream().noneMatch(s -> s.key().equals(app))) {
            throw new EngineException(EngineException.Kind.INVALID, "There is no app '" + app + "'", Map.of("app", "Unknown"));
        }
        Integer count = jdbc.queryForObject("select count(*) from webhooks", Integer.class);
        if (count != null && count >= 50) {
            throw new EngineException(EngineException.Kind.INVALID, "There are already 50 webhooks. Remove one first.");
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String secret = "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        SecretBox.Sealed sealed = box.seal(secret, PURPOSE);
        Long id = jdbc.queryForObject("""
                insert into webhooks (name, url, secret_nonce, secret_enc, events, app_key, created_by) values (?, ?, ?, ?, ?, ?, ?) returning id""",
                Long.class, n, uri.toString(), sealed.nonce(), sealed.data(), ev.toArray(String[]::new), app, createdBy);
        return new Created(new Hook(id == null ? 0 : id, n, uri.toString(), List.copyOf(ev), app, true, createdBy, Instant.now()), secret);
    }

    public List<Hook> list() {
        return jdbc.query("select id, name, url, events, app_key, active, created_by, created_at from webhooks order by id",
                (rs, i) -> new Hook(rs.getLong(1), rs.getString(2), rs.getString(3), List.of((String[]) rs.getArray(4).getArray()), rs.getString(5),
                        rs.getBoolean(6), rs.getString(7), rs.getTimestamp(8).toInstant()));
    }

    public String setActive(long id, boolean active) {
        String name = jdbc.query("update webhooks set active = ? where id = ? returning name", rs -> rs.next() ? rs.getString(1) : null, active, id);
        if (name == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such webhook");
        }
        return name;
    }

    public String delete(long id) {
        String name = jdbc.query("delete from webhooks where id = ? returning name", rs -> rs.next() ? rs.getString(1) : null, id);
        if (name == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such webhook");
        }
        return name;
    }

    public List<Delivery> deliveries(long hookId, int limit) {
        return jdbc.query("""
                select id, event, status, attempts, last_status, last_error, created_at, sent_at from webhook_deliveries
                where webhook_id = ? order by created_at desc limit ?""",
                (rs, i) -> new Delivery(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getInt(4), (Integer) rs.getObject(5),
                        rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant()),
                hookId, Math.max(1, Math.min(limit, 100)));
    }

    /** Queues a "ping" message to one webhook, to check the other system receives it. */
    public UUID ping(long hookId, User by) {
        if (jdbc.queryForObject("select count(*) from webhooks where id = ?", Integer.class, hookId) == 0) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such webhook");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event", "ping");
        body.put("actor", Map.of("id", by.id(), "name", by.name()));
        return queue(hookId, "ping", body);
    }

    URI checkUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.strip());
        } catch (IllegalArgumentException e) {
            throw new EngineException(EngineException.Kind.INVALID, "That isn't a web address", Map.of("url", "Not a web address"));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("https") && !(scheme.equals("http") && settings.httpOk())) {
            throw new EngineException(EngineException.Kind.INVALID, "Use an https:// address" + (settings.httpOk() ? " or http://" : ""), Map.of("url", "https only"));
        }
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.toString().length() > 500) {
            throw new EngineException(EngineException.Kind.INVALID, "Use a plain web address with a host name and no user name or password", Map.of("url", "Not allowed"));
        }
        if (!settings.privateOk()) {
            refuseInternal(uri.getHost());
        }
        return uri;
    }

    /** Refuses hosts that resolve to this machine or the internal network, unless allow-private is set. */
    private void refuseInternal(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (internal(a)) {
                    throw new EngineException(EngineException.Kind.INVALID, host + " is inside your own network. Ask whoever runs the server to allow that (WG_WEBHOOKS_ALLOW_PRIVATE)",
                            Map.of("url", "Internal address"));
                }
            }
        } catch (UnknownHostException e) {
            throw new EngineException(EngineException.Kind.INVALID, "Can't find " + host, Map.of("url", "Unknown host"));
        }
    }

    static boolean internal(InetAddress a) {
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int x = b[0] & 0xff, y = b[1] & 0xff;
            return x == 100 && y >= 64 && y <= 127 || x == 0 || x >= 240 || x == 192 && y == 0 && (b[2] & 0xff) == 0;
        }
        return (b[0] & 0xfe) == 0xfc; // IPv6 unique local fc00::/7
    }

    // ---------------------------------------------------------------- queuing (same transaction as the change)

    public void afterChange(List<CaseFlow.Touched> touched, User actor) {
        List<Hook> hooks = jdbc.query("select id, name, url, events, app_key, active, created_by, created_at from webhooks where active",
                (rs, i) -> new Hook(rs.getLong(1), rs.getString(2), rs.getString(3), List.of((String[]) rs.getArray(4).getArray()), rs.getString(5),
                        true, rs.getString(7), rs.getTimestamp(8).toInstant()));
        if (hooks.isEmpty()) {
            return;
        }
        for (CaseFlow.Touched t : touched) {
            CaseState s = t.state();
            for (AuditEvent e : t.outcome().events()) {
                if (!EVENTS.contains(e.type())) {
                    continue;
                }
                Map<String, Object> body = null;
                for (Hook h : hooks) {
                    if (!h.events().contains(e.type()) || h.appKey() != null && !h.appKey().equals(s.appKey)) {
                        continue;
                    }
                    if (body == null) {
                        body = payload(e, s, actor);
                    }
                    queue(h.id(), e.type(), body);
                }
            }
        }
    }

    private Map<String, Object> payload(AuditEvent e, CaseState s, User actor) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event", e.type());
        body.put("at", e.at() == null ? Instant.now() : e.at());
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", s.id);
        c.put("number", s.number);
        c.put("title", s.title);
        c.put("app", s.appKey);
        c.put("appVersion", s.appVersion);
        c.put("status", s.status.name());
        c.put("parentId", s.parentId);
        body.put("case", c);
        if (e.runId() != null) {
            s.run(e.runId()).ifPresent(r -> body.put("task", task(s, r)));
        }
        body.put("summary", e.summary());
        body.put("actor", Map.of("id", e.actorId() == null ? actor.id() : e.actorId(), "name", e.actorName() == null ? actor.name() : e.actorName()));
        return body;
    }

    private Map<String, Object> task(CaseState s, TaskRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        TaskDef t = apps.engine(s.appKey, s.appVersion).app().task(r.taskKey);
        m.put("runId", r.id);
        m.put("key", r.taskKey);
        m.put("title", t == null ? r.taskKey : t.title());
        m.put("status", r.status.name());
        m.put("group", r.assignedGroup);
        m.put("assignedTo", r.claimedBy != null ? r.claimedBy : r.assignedUser);
        m.put("dueAt", r.dueAt);
        return m;
    }

    private UUID queue(long hookId, String event, Map<String, Object> body) {
        UUID id = UUID.randomUUID();
        Map<String, Object> withId = new LinkedHashMap<>();
        withId.put("id", id);
        withId.putAll(body);
        try {
            jdbc.update("insert into webhook_deliveries (id, webhook_id, event, payload) values (?, ?, ?, ?)", id, hookId, event, json.writeValueAsString(withId));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        return id;
    }

    // ---------------------------------------------------------------- sending

    @Scheduled(fixedDelayString = "${workflow-god.webhooks.delay-ms:5000}", initialDelay = 7000)
    public void tick() {
        int n;
        do {
            n = sendDue(20);
        } while (n == 20);
    }

    /** Sends up to {@code batch} due deliveries. Returns how many were looked at. */
    public int sendDue(int batch) {
        Integer n = tx.execute(t -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select d.id, d.event, d.payload, d.attempts, w.url, w.secret_nonce, w.secret_enc, w.active
                    from webhook_deliveries d join webhooks w on w.id = d.webhook_id
                    where d.status = 'PENDING' and d.next_attempt_at <= now() order by d.created_at limit ? for update of d skip locked""", batch);
            for (Map<String, Object> r : rows) {
                UUID id = (UUID) r.get("id");
                int attempts = ((Number) r.get("attempts")).intValue() + 1;
                Integer code = null;
                String error = null;
                if (!Boolean.TRUE.equals(r.get("active"))) {
                    error = "The webhook is switched off";
                } else {
                    try {
                        URI uri = URI.create((String) r.get("url"));
                        if (!settings.privateOk()) {
                            refuseInternal(uri.getHost()); // checked again at send time, in case the name now points inside
                        }
                        String secret = box.open((byte[]) r.get("secret_nonce"), (byte[]) r.get("secret_enc"), PURPOSE);
                        String body = (String) r.get("payload");
                        String ts = String.valueOf(Instant.now().getEpochSecond());
                        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                                .header("Content-Type", "application/json")
                                .header("User-Agent", "WorkflowGod-Webhooks/1")
                                .header("X-WG-Event", (String) r.get("event"))
                                .header("X-WG-Delivery", id.toString())
                                .header("X-WG-Timestamp", ts)
                                .header("X-WG-Signature", "sha256=" + sign(secret, ts + "." + body))
                                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
                        HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
                        code = res.statusCode();
                        if (code < 200 || code >= 300) {
                            error = "The other system answered " + code;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        error = "Stopped";
                    } catch (Exception e) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                }
                if (error == null) {
                    jdbc.update("update webhook_deliveries set status = 'SENT', attempts = ?, last_status = ?, last_error = null, sent_at = now() where id = ?",
                            attempts, code, id);
                } else {
                    boolean giveUp = attempts >= MAX_ATTEMPTS || "The webhook is switched off".equals(error);
                    log.warn("Webhook delivery {} failed (try {}): {}", id, attempts, error);
                    jdbc.update("update webhook_deliveries set status = ?, attempts = ?, last_status = ?, last_error = ?, next_attempt_at = ? where id = ?",
                            giveUp ? "FAILED" : "PENDING", attempts, code, error.length() > 300 ? error.substring(0, 300) : error,
                            Timestamp.from(Instant.now().plus(Duration.ofMinutes((long) Math.pow(2, attempts)))), id);
                }
            }
            return rows.size();
        });
        return n == null ? 0 : n;
    }

    static String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
