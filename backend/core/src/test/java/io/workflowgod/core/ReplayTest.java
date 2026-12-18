package io.workflowgod.core;

import io.workflowgod.core.replay.ReplayRunner;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayTest {

    @Test
    void everySavedCaseOfTheSampleAppPlaysThrough() throws Exception {
        List<ReplayRunner.Result> results = new ReplayRunner(SampleApp.load(), SampleApp.users()).runAll(SampleApp.DIR);
        assertThat(results).isNotEmpty();
        assertThat(results).allSatisfy(r -> assertThat(r.passed()).as(r.name() + ": " + r.message()).isTrue());
    }
}
