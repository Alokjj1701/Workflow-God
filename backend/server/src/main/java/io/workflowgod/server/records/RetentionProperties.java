package io.workflowgod.server.records;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How long finished cases are kept.
 *
 * @param finishedCaseDays remove a finished case (completed, rejected or cancelled), with its sub-cases,
 *                         history, comments and files, this many days after it finished; 0 or empty keeps
 *                         everything (the default)
 */
@ConfigurationProperties("workflow-god.retention")
public record RetentionProperties(Integer finishedCaseDays) {

    public int days() {
        return finishedCaseDays == null || finishedCaseDays < 0 ? 0 : finishedCaseDays;
    }

    public boolean on() {
        return days() > 0;
    }
}
