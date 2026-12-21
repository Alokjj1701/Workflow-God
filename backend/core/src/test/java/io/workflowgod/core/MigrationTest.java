package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.diff.Migration;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.model.AppDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Moving running cases to a newer version of their app. */
class MigrationTest {

    @TempDir
    Path tmp;

    AppDefinition v1;
    Engine engine;
    Map<String, User> users;

    @BeforeEach
    void setUp() {
        v1 = SampleApp.load();
        engine = new Engine(v1, Clock.systemUTC());
        users = SampleApp.users();
    }

    private CaseState atIntake() {
        return engine.start("c" + System.nanoTime(), 1001, 1, users.get("asha"), Outcome.empty());
    }

    private CaseState atApproval() {
        CaseState c = atIntake();
        Outcome out = Outcome.empty();
        engine.submit(c, c.openRunFor("proposal_intake").orElseThrow().id, Map.of("project_name", "New data centre", "department", "Engineering",
                "budget_amount", 1000, "summary", "Move servers"), users.get("asha"), out);
        engine.submit(c, c.openRunFor("technical_review").orElseThrow().id, Map.of("technical_verdict", "Looks good"), users.get("priya"), out);
        assertThat(c.openRunFor("final_approval")).isPresent();
        return c;
    }

    private AppDefinition v2(String file, String from, String to) throws Exception {
        Path dir = SampleApp.copy(tmp.resolve("v2-" + System.nanoTime()));
        CheckerTest.replace(dir.resolve(file), from, to);
        var r = Checker.check(dir);
        assertThat(r.ok()).as(r.problems().toString()).isTrue();
        return r.app();
    }

    @Test
    void smallChangesMoveEveryCase() throws Exception {
        AppDefinition v2 = v2("tasks/final-approval.yaml", "title: Final approval", "title: Final sign-off");
        AppDiff.Result d = AppDiff.compare(v1, v2);
        assertThat(d.overall()).isEqualTo(AppDiff.Kind.SMALL);
        assertThat(Migration.check(d, v2, List.of(atApproval())).canMove()).isTrue();
    }

    @Test
    void aChangeThatNeedsCareMovesOnlyCasesThatHaveNotReachedIt() throws Exception {
        AppDefinition v2 = v2("tasks/final-approval.yaml", "      - approval_notes\n", "      - approval_notes\n      - field: legal_notes\n        required: true\n");
        AppDiff.Result d = AppDiff.compare(v1, v2);
        assertThat(d.overall()).isEqualTo(AppDiff.Kind.NEEDS_CARE);

        assertThat(Migration.check(d, v2, List.of(atIntake())).canMove()).isTrue();
        Migration.Verdict late = Migration.check(d, v2, List.of(atApproval()));
        assertThat(late.canMove()).isFalse();
        assertThat(late.reason()).contains("already reached \"Final approval\"");
    }

    @Test
    void aBigChangeKeepsEveryCaseOnItsVersion() throws Exception {
        AppDefinition v2 = v2("workflows/proposal-review.yaml", "    after: proposal_intake\n    when:", "    after: technical_review\n    when:");
        Migration.Verdict v = Migration.check(AppDiff.compare(v1, v2), v2, List.of(atIntake()));
        assertThat(v.canMove()).isFalse();
        assertThat(v.reason()).contains("big change");
    }

    @Test
    void aMovedCaseRunsANewStepWhenItGetsThere() throws Exception {
        Path dir = SampleApp.copy(tmp.resolve("v2"));
        CheckerTest.replace(dir.resolve("workflows/proposal-review.yaml"), "  - task: final_approval\n",
                "  - task: legal_review_2\n    after: technical_review\n  - task: final_approval\n");
        Files.writeString(dir.resolve("tasks/legal-review-2.yaml"), Files.readString(dir.resolve("tasks/legal-review.yaml"))
                .replace("key: legal_review", "key: legal_review_2").replace("number: 3", "number: 5").replace("title: Legal review", "title: Second look"));
        var r = Checker.check(dir);
        assertThat(r.ok()).as(r.problems().toString()).isTrue();
        AppDefinition v2 = r.app();
        AppDiff.Result d = AppDiff.compare(v1, v2);
        assertThat(d.overall()).isEqualTo(AppDiff.Kind.NEEDS_CARE);

        assertThat(Migration.check(d, v2, List.of(atApproval())).canMove()).as("already past technical review").isFalse();

        CaseState c = atIntake();
        assertThat(Migration.check(d, v2, List.of(c)).canMove()).isTrue();
        Engine e2 = new Engine(v2, Clock.systemUTC());
        assertThatThrownBy(() -> e2.moveTo(c, 2, users.get("asha"), Outcome.empty())).isInstanceOf(EngineException.class);
        Outcome out = Outcome.empty();
        e2.moveTo(c, 2, users.get("meera"), out);
        assertThat(c.appVersion).isEqualTo(2);
        assertThat(c.steps).containsEntry("legal_review_2", CaseState.StepStatus.PENDING);
        assertThat(out.events()).extracting(ev -> ev.summary()).anyMatch(s -> s.contains("from design version 1 to version 2"));

        e2.submit(c, c.openRunFor("proposal_intake").orElseThrow().id, Map.of("project_name", "New data centre", "department", "Engineering",
                "budget_amount", 1000, "summary", "Move servers"), users.get("asha"), out);
        e2.submit(c, c.openRunFor("technical_review").orElseThrow().id, Map.of("technical_verdict", "Looks good"), users.get("priya"), out);
        assertThat(c.openRunFor("legal_review_2")).as("the new step opens on the new version").isPresent();
    }
}
