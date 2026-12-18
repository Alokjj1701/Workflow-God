package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.Problem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CheckerTest {

    @TempDir
    Path tmp;

    @Test
    void sampleAppIsValid() {
        LoadResult r = Checker.check(SampleApp.DIR);
        assertThat(r.errors()).isEmpty();
        assertThat(r.ok()).isTrue();
    }

    @Test
    void findsEveryBrokenReferenceInOneGo() throws Exception {
        Path app = SampleApp.copy(tmp.resolve("app"));
        replace(app.resolve("tasks/technical-review.yaml"), "- risk_notes", "- risk_notez");
        replace(app.resolve("tasks/legal-review.yaml"), "group:Legal", "group:Lawyers");
        replace(app.resolve("workflows/proposal-review.yaml"), "budget_amount > 500000", "budget > 500000");
        replace(app.resolve("tasks/final-approval.yaml"), "include: proposal_questions", "include: proposal_stuff");

        LoadResult r = Checker.check(app);

        assertThat(r.ok()).isFalse();
        assertThat(r.errors()).extracting(Problem::message).contains(
                "There is no field called 'risk_notez'",
                "There is no group called 'Lawyers' in groups.yaml",
                "The condition mentions 'budget', which is not a field",
                "There is no question set called 'proposal_stuff'");
    }

    @Test
    void refusesFilesThatBreakTheirRules() throws Exception {
        Path app = SampleApp.copy(tmp.resolve("app"));
        replace(app.resolve("fields/proposal.yaml"), "type: money", "type: currency");
        LoadResult r = Checker.check(app);
        assertThat(r.ok()).isFalse();
        assertThat(r.errors()).anySatisfy(p -> assertThat(p.file()).isEqualTo("fields/proposal.yaml"));
    }

    @Test
    void refusesSendingBackToALaterTask() throws Exception {
        Path app = SampleApp.copy(tmp.resolve("app"));
        replace(app.resolve("tasks/technical-review.yaml"), "to: [proposal_intake]", "to: [final_approval]");
        LoadResult r = Checker.check(app);
        assertThat(r.errors()).extracting(Problem::message).anyMatch(m -> m.contains("does not come before"));
    }

    @Test
    void refusesLoopsInTheFlow() throws Exception {
        Path app = SampleApp.copy(tmp.resolve("app"));
        replace(app.resolve("workflows/proposal-review.yaml"), "  - task: proposal_intake\n", "  - task: proposal_intake\n    after: final_approval\n");
        LoadResult r = Checker.check(app);
        assertThat(r.ok()).isFalse();
    }

    @Test
    void refusesBadConditions() throws Exception {
        Path app = SampleApp.copy(tmp.resolve("app"));
        replace(app.resolve("tasks/technical-review.yaml"), "budget_amount > 1000000", "budget_amount >> 1000000");
        LoadResult r = Checker.check(app);
        assertThat(r.errors()).extracting(Problem::where).anyMatch(w -> w.contains("required_when"));
    }

    static void replace(Path file, String from, String to) throws Exception {
        String s = Files.readString(file);
        assertThat(s).contains(from);
        Files.writeString(file, s.replace(from, to));
    }
}
