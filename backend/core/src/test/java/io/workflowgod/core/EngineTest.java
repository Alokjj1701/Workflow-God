package io.workflowgod.core;

import io.workflowgod.core.engine.AuditEvent;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.TaskRun;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.form.ResolvedForm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EngineTest {

    private Engine engine;
    private Map<String, User> users;
    private CaseState c;
    private Outcome out;

    @BeforeEach
    void setUp() {
        engine = new Engine(SampleApp.load(), Clock.systemUTC());
        users = SampleApp.users();
        out = Outcome.empty();
        c = engine.start("c1", 1001, 1, users.get("asha"), out);
    }

    private String open(String step) {
        return c.openRunFor(step).orElseThrow().id;
    }

    private void intake(long budget) {
        engine.submit(c, open("proposal_intake"), Map.of(
                "project_name", "New data centre", "department", "Engineering",
                "budget_amount", budget, "summary", "Move servers"), users.get("asha"), out);
    }

    @Test
    void onlyTheRightGroupCanStartOrWork() {
        assertThatThrownBy(() -> engine.start("c2", 1002, 1, users.get("priya"), Outcome.empty()))
                .isInstanceOf(EngineException.class).hasMessageContaining("can't start");
        assertThatThrownBy(() -> engine.submit(c, open("proposal_intake"), Map.of(), users.get("priya"), out))
                .hasMessageContaining("isn't in Requesters");
    }

    @Test
    void submittingRunsTheNextStepsSideBySide() {
        intake(2_500_000);
        assertThat(c.openRuns()).extracting(r -> r.stepKey).containsExactlyInAnyOrder("technical_review", "legal_review");
        assertThat(c.title).isEqualTo("Proposal: New data centre");
        assertThat(out.submissions()).hasSize(1);
        assertThat(out.events()).extracting(AuditEvent::summary).contains("Asha Rao submitted Proposal intake.");
    }

    @Test
    void validatesAnswersWithPlainMessagesByField() {
        EngineException e = (EngineException) org.assertj.core.api.Assertions.catchThrowable(() ->
                engine.submit(c, open("proposal_intake"), Map.of("budget_amount", "-5", "department", "Marketing"), users.get("asha"), out));
        assertThat(e.fieldErrors()).containsEntry("project_name", "Project name is required")
                .containsEntry("budget_amount", "Total budget must be at least 0")
                .containsKey("department");
        assertThat(c.steps.get("proposal_intake")).isEqualTo(CaseState.StepStatus.ACTIVE);
    }

    @Test
    void ignoresFieldsThePersonMayNotEdit() {
        intake(90_000);
        engine.submit(c, open("technical_review"), Map.of("technical_verdict", "Looks good", "budget_amount", 1), users.get("priya"), out);
        assertThat(c.answers.get("budget_amount").toString()).isEqualTo("90000");
    }

    @Test
    void hidesSectionsFromPeopleOutsideTheirGroups() {
        intake(2_500_000);
        TaskRun legal = c.openRunFor("legal_review").orElseThrow();
        ResolvedForm asSeenByReviewer = engine.form(c, legal, users.get("priya"), null);
        assertThat(asSeenByReviewer.sections()).extracting(ResolvedForm.Section::title).containsExactly("Proposal details");
        ResolvedForm asSeenByLegal = engine.form(c, legal, users.get("lena"), null);
        assertThat(asSeenByLegal.sections()).extracting(ResolvedForm.Section::title).containsExactly("Proposal details", "Legal questions");
    }

    @Test
    void requiredWhenFollowsOtherAnswers() {
        intake(2_500_000);
        TaskRun tech = c.openRunFor("technical_review").orElseThrow();
        ResolvedForm form = engine.form(c, tech, users.get("priya"), null);
        assertThat(form.allFields()).filteredOn(f -> f.key().equals("security_signoff")).first()
                .satisfies(f -> assertThat(f.required()).isTrue());
    }

    @Test
    void sendBackReopensTheEarlierTaskAndPutsLaterOnesOnHold() {
        intake(2_500_000);
        String tech = open("technical_review");
        assertThatThrownBy(() -> engine.sendBack(c, tech, "proposal_intake", " ", users.get("priya"), out))
                .hasMessageContaining("why");
        engine.sendBack(c, tech, "proposal_intake", "Add a start date", users.get("priya"), out);

        assertThat(c.openRuns()).extracting(r -> r.stepKey).containsExactly("proposal_intake");
        assertThat(c.steps.get("legal_review")).isEqualTo(CaseState.StepStatus.PENDING);
        assertThat(c.runs).filteredOn(r -> r.stepKey.equals("legal_review")).first()
                .satisfies(r -> assertThat(r.status).isEqualTo(TaskRun.Status.CANCELLED));
        // Answers stay filled in for the person to correct.
        ResolvedForm form = engine.form(c, c.openRunFor("proposal_intake").orElseThrow(), users.get("asha"), null);
        assertThat(form.allFields()).filteredOn(f -> f.key().equals("project_name")).first()
                .satisfies(f -> assertThat(f.value()).isEqualTo("New data centre"));
    }

    @Test
    void reopenWithoutKeepingAnswersStartsTheFormEmptyButKeepsHistory() {
        intake(90_000);
        engine.submit(c, open("technical_review"), Map.of("technical_verdict", "Looks good", "risk_notes", "None"), users.get("priya"), out);
        engine.submit(c, open("final_approval"), Map.of(), users.get("vikram"), out);
        assertThat(c.status).isEqualTo(CaseState.Status.COMPLETED);

        assertThatThrownBy(() -> engine.reopen(c, "technical_review", Engine.ReopenMode.FROM_HERE, false, "x", users.get("priya"), out))
                .hasMessageContaining("Only Admins");
        engine.reopen(c, "technical_review", Engine.ReopenMode.FROM_HERE, false, "New finding", users.get("meera"), out);

        assertThat(c.status).isEqualTo(CaseState.Status.ACTIVE);
        TaskRun reopened = c.openRunFor("technical_review").orElseThrow();
        assertThat(reopened.fresh).isTrue();
        ResolvedForm form = engine.form(c, reopened, users.get("priya"), null);
        assertThat(form.allFields()).filteredOn(f -> f.key().equals("risk_notes")).first()
                .satisfies(f -> assertThat(f.value()).isNull());
        assertThat(c.answers.get("risk_notes")).isEqualTo("None");
        assertThat(c.steps.get("final_approval")).isEqualTo(CaseState.StepStatus.PENDING);
        assertThat(engine.reopenPreview(c, "technical_review", Engine.ReopenMode.FROM_HERE)).containsExactly("technical_review", "final_approval");
    }

    @Test
    void editWithoutReopeningRecordsOldAndNewValues() {
        intake(900_000);
        Outcome editOut = Outcome.empty();
        Map<String, Object> change = new HashMap<>();
        change.put("budget_amount", 1_250_000);
        engine.edit(c, c.lastSubmittedRunFor("proposal_intake").orElseThrow().id, change, "Typo", users.get("meera"), editOut);

        assertThat(c.answers.get("project_name")).isEqualTo("New data centre");
        AuditEvent e = editOut.events().get(0);
        assertThat(e.changes()).extracting(AuditEvent.Change::sentence).containsExactly("Total budget changed from 900,000 to 1,250,000");
        assertThat(c.openRuns()).extracting(r -> r.stepKey).containsExactlyInAnyOrder("technical_review", "legal_review");
    }

    @Test
    void attachmentsFollowTheTaskSettings() {
        engine.attach(c, open("proposal_intake"), "f1", "budget.xlsx", users.get("asha"), out);
        assertThat(c.openRunFor("proposal_intake").orElseThrow().fileIds).containsExactly("f1");
        intake(90_000);
        engine.submit(c, open("technical_review"), Map.of("technical_verdict", "Looks good"), users.get("priya"), out);
        assertThatThrownBy(() -> engine.attach(c, open("final_approval"), "f2", "x.pdf", users.get("vikram"), out))
                .hasMessageContaining("doesn't take attachments");
    }

    @Test
    void rejectEndsTheCase() {
        intake(2_500_000);
        engine.reject(c, open("legal_review"), "Contract too risky", users.get("lena"), out);
        assertThat(c.status).isEqualTo(CaseState.Status.REJECTED);
        assertThat(c.openRuns()).isEmpty();
        assertThat(out.events()).extracting(AuditEvent::note).contains("Contract too risky");
        assertThat(List.copyOf(c.steps.values())).doesNotContain(CaseState.StepStatus.ACTIVE);
    }
}
