package io.workflowgod.server.records;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the retention clean-up a few times a day when it is switched on. */
@Component
public class RetentionWorker {

    private static final Logger log = LoggerFactory.getLogger(RetentionWorker.class);
    private final Retention retention;

    public RetentionWorker(Retention retention) {
        this.retention = retention;
    }

    @Scheduled(initialDelayString = "${workflow-god.retention.check-delay-ms:600000}", fixedDelayString = "${workflow-god.retention.check-delay-ms:21600000}")
    public void run() {
        try {
            retention.run(null);
        } catch (RuntimeException e) {
            log.warn("Retention clean-up failed; will try again later", e);
        }
    }
}
