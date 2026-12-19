package io.workflowgod.server.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Sends the notification outbox every few seconds. A failed message is tried again later (after
 * 1, 4, 9, 16 minutes); after 5 tries it is marked FAILED and left for an admin to look at.
 * Rows are locked while being sent, so several servers can run this safely.
 */
@Component
public class OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    static final int MAX_ATTEMPTS = 5;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Map<String, Channel> channels;

    public OutboxWorker(JdbcTemplate jdbc, TransactionTemplate tx, List<Channel> channels) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.channels = channels.stream().collect(Collectors.toMap(Channel::name, Function.identity()));
    }

    @Scheduled(fixedDelayString = "${workflow-god.outbox-delay-ms:5000}", initialDelay = 5000)
    public void tick() {
        int sent;
        do {
            sent = runOnce(50);
        } while (sent == 50);
    }

    /** Sends up to {@code batch} due messages. Returns how many were looked at. */
    public int runOnce(int batch) {
        Integer n = tx.execute(t -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select id, channel, recipient, subject, body, attempts from notification_outbox
                    where status = 'PENDING' and next_attempt_at <= now() order by id limit ? for update skip locked""", batch);
            for (Map<String, Object> r : rows) {
                long id = ((Number) r.get("id")).longValue();
                int attempts = ((Number) r.get("attempts")).intValue() + 1;
                Channel ch = channels.get((String) r.get("channel"));
                try {
                    if (ch == null) {
                        throw new IllegalStateException("No channel called " + r.get("channel"));
                    }
                    ch.send((String) r.get("recipient"), (String) r.get("subject"), (String) r.get("body"));
                    jdbc.update("update notification_outbox set status = 'SENT', attempts = ?, sent_at = now(), last_error = null where id = ?", attempts, id);
                } catch (Exception e) {
                    boolean giveUp = attempts >= MAX_ATTEMPTS;
                    log.warn("Could not send {} to {} (try {}): {}", r.get("channel"), r.get("recipient"), attempts, e.getMessage());
                    jdbc.update("update notification_outbox set status = ?, attempts = ?, last_error = ?, next_attempt_at = ? where id = ?",
                            giveUp ? "FAILED" : "PENDING", attempts, String.valueOf(e.getMessage()),
                            Timestamp.from(Instant.now().plus(Duration.ofMinutes((long) attempts * attempts))), id);
                }
            }
            return rows.size();
        });
        return n == null ? 0 : n;
    }
}
