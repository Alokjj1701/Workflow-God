package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.model.AppDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DiffTest {

    @TempDir
    Path tmp;

    @Test
    void noChangeMeansNoDifferences() {
        AppDefinition a = SampleApp.load();
        assertThat(AppDiff.compare(a, a).isEmpty()).isTrue();
    }

    @Test
    void anOptionalQuestionForReviewersOnlyIsSmall() throws Exception {
        Path v2 = SampleApp.copy(tmp.resolve("v2"));
        Files.writeString(v2.resolve("fields/review.yaml"), Files.readString(v2.resolve("fields/review.yaml"))
                + "data_residency:\n  label: Where data is stored\n  type: choice\n  options: [India, EU]\n");
        CheckerTest.replace(v2.resolve("tasks/technical-review.yaml"), "      - risk_notes\n", "      - risk_notes\n      - data_residency\n");

        AppDiff.Result d = AppDiff.compare(SampleApp.load(), Checker.check(v2).app());

        assertThat(d.overall()).isEqualTo(AppDiff.Kind.SMALL);
        assertThat(d.changes()).extracting(AppDiff.Change::sentence)
                .contains("\"Technical review\" gets 1 new question: Where data is stored.");
    }

    @Test
    void reorderingTheFlowIsBig() throws Exception {
        Path v2 = SampleApp.copy(tmp.resolve("v2"));
        CheckerTest.replace(v2.resolve("workflows/proposal-review.yaml"), "    after: proposal_intake\n    when:", "    after: technical_review\n    when:");
        AppDiff.Result d = AppDiff.compare(SampleApp.load(), Checker.check(v2).app());
        assertThat(d.overall()).isEqualTo(AppDiff.Kind.BIG);
    }

    @Test
    void aNewRequiredQuestionNeedsCare() throws Exception {
        Path v2 = SampleApp.copy(tmp.resolve("v2"));
        CheckerTest.replace(v2.resolve("tasks/final-approval.yaml"), "      - approval_notes\n", "      - approval_notes\n      - field: legal_notes\n        required: true\n");
        AppDiff.Result d = AppDiff.compare(SampleApp.load(), Checker.check(v2).app());
        assertThat(d.overall()).isEqualTo(AppDiff.Kind.NEEDS_CARE);
    }
}
