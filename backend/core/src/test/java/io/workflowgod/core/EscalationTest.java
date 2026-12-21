package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class EscalationTest {

    @TempDir
    Path tmp;

    @Test
    void aTaskThatStaysOverdueIsEscalatedOnce() throws Exception {
        Path dir = SampleApp.copy(tmp.resolve("app"));
        CheckerTest.replace(dir.resolve("tasks/proposal-intake.yaml"), "assigned_to: group:Requesters",
                "assigned_to: group:Requesters\ndue_in: 4h\nescalate:\n  after: 1d\n  to: group:Approvers");
        var r = Checker.check(dir);
        assertThat(r.ok()).as(r.problems().toString()).isTrue();

        Instant start = Instant.parse("2026-12-21T09:00:00Z");
        var engine = new Engine(r.app(), Clock.fixed(start, ZoneId.of("UTC")));
        var c = engine.start("c1", 1, 1, SampleApp.users().get("asha"), Outcome.empty());
        var run = c.openRunFor("proposal_intake").orElseThrow();
        assertThat(run.dueAt).isEqualTo(start.plus(Duration.ofHours(4)));
        assertThat(run.escalateAt).isEqualTo(start.plus(Duration.ofHours(28)));

        Outcome out = Outcome.empty();
        assertThat(engine.escalate(c, run.id, out)).isTrue();
        assertThat(out.events()).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo("task.escalated");
            assertThat(e.summary()).contains("Approvers");
        });
        assertThat(run.escalateAt).isNull();
        assertThat(engine.escalate(c, run.id, Outcome.empty())).as("only once").isFalse();
    }

    @Test
    void escalationNeedsADueTimeAndAGroupThatExists() throws Exception {
        Path dir = SampleApp.copy(tmp.resolve("app2"));
        CheckerTest.replace(dir.resolve("tasks/proposal-intake.yaml"), "assigned_to: group:Requesters",
                "assigned_to: group:Requesters\nescalate:\n  after: 1d\n  to: group:Nobody");
        String problems = Checker.check(dir).problems().toString();
        assertThat(problems).contains("needs due_in", "no group called 'Nobody'");
    }
}
