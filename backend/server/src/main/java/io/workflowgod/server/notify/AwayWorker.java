package io.workflowgod.server.notify;

import io.workflowgod.server.WgProperties;
import io.workflowgod.server.auth.Away;
import io.workflowgod.server.cases.CaseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/** When someone's out-of-office period starts, hands the tasks they have to the person covering for them. */
@Component
public class AwayWorker {

    private static final Logger log = LoggerFactory.getLogger(AwayWorker.class);

    private final Away away;
    private final CaseService cases;
    private final WgProperties props;

    public AwayWorker(Away away, CaseService cases, WgProperties props) {
        this.away = away;
        this.cases = cases;
        this.props = props;
    }

    @Scheduled(initialDelayString = "${workflow-god.away-delay-ms:60000}", fixedDelayString = "${workflow-god.away-delay-ms:900000}")
    public void run() {
        for (Away.Period p : away.startedNotApplied(LocalDate.now(props.zone()))) {
            try {
                int n = cases.handOverForAway(p);
                if (n > 0) {
                    log.info("{} is away: handed {} open task(s) to {}", p.userId(), n, p.delegateId());
                }
            } catch (RuntimeException e) {
                log.warn("Could not hand over tasks for {}; will try again", p.userId(), e);
            }
        }
    }
}
