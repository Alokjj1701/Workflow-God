package io.workflowgod.server.notify;

import io.workflowgod.core.model.TaskDef;
import io.workflowgod.server.app.AppRegistry;
import io.workflowgod.server.auth.Sessions;
import io.workflowgod.server.cases.CaseRepository;
import io.workflowgod.server.cases.CaseService;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Once a minute: tells people about tasks that passed their due time (once per task run), escalates tasks that stayed overdue, and clears old sign-ins. */
@Component
public class SlaWatcher {

    private final CaseRepository repo;
    private final NotificationService notices;
    private final AppRegistry apps;
    private final TransactionTemplate tx;
    private final Sessions sessions;
    private final CaseService cases;

    public SlaWatcher(CaseRepository repo, NotificationService notices, AppRegistry apps, TransactionTemplate tx, Sessions sessions,
                      @Lazy CaseService cases) {
        this.cases = cases;
        this.repo = repo;
        this.notices = notices;
        this.apps = apps;
        this.tx = tx;
        this.sessions = sessions;
    }

    @Scheduled(fixedDelayString = "${workflow-god.sla-delay-ms:60000}", initialDelay = 15000)
    public void tick() {
        runOnce();
        try {
            cases.escalateDue();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(SlaWatcher.class).warn("Escalation check failed; will try again", e);
        }
        sessions.purgeExpired();
    }

    public int runOnce() {
        Integer n = tx.execute(t -> {
            var due = repo.overdueToNotify(200);
            for (CaseRepository.Overdue o : due) {
                TaskDef task = apps.engine(o.appKey(), o.appVersion()).app().task(o.taskKey());
                notices.overdue(o.runId(), o.caseId(), o.caseTitle(), task == null ? o.taskKey() : task.title(), o.assignedGroup(), o.assignedUser(), o.claimedBy());
                repo.markOverdueNotified(o.runId());
            }
            return due.size();
        });
        return n == null ? 0 : n;
    }
}
