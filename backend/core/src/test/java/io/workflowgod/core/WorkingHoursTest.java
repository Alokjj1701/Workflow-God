package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.diff.AppDiff;
import io.workflowgod.core.engine.Durations;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.Outcome;
import io.workflowgod.core.model.WorkingHours;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkingHoursTest {

    @TempDir
    Path tmp;

    final WorkingHours india = new WorkingHours("Asia/Kolkata", List.of("Mon", "Tue", "Wed", "Thu", "Fri"), "09:00", "18:00", List.of("2026-12-25"));

    private Instant at(String local) {
        return java.time.LocalDateTime.parse(local).atZone(ZoneId.of("Asia/Kolkata")).toInstant();
    }

    @Test
    void workingTimeSkipsNightsWeekendsAndHolidays() {
        // Thursday 24 Dec, 16:00 + 8 working hours: 2 hours Thursday, Friday is a holiday, weekend, 6 hours Monday.
        assertThat(india.add(at("2026-12-24T16:00"), Duration.ofHours(8))).isEqualTo(at("2026-12-28T15:00"));
        // Started at night: the clock starts when the office opens.
        assertThat(india.add(at("2026-12-21T22:30"), Duration.ofHours(1))).isEqualTo(at("2026-12-22T10:00"));
        // Two working days from Monday 10:00 is Wednesday 10:00.
        assertThat(india.add(at("2026-12-21T10:00"), Durations.working("2d", india))).isEqualTo(at("2026-12-23T10:00"));
        // A working week from Monday 09:00 is five working days; Christmas doesn't count, so it ends next Monday at closing time.
        assertThat(india.add(at("2026-12-21T09:00"), Durations.working("1w", india))).isEqualTo(at("2026-12-28T18:00"));
    }

    @Test
    void badSettingsAreExplainedInPlainWords() {
        assertThat(new WorkingHours("Mars/Base", null, null, null, null).problem()).contains("isn't a time zone");
        assertThat(new WorkingHours("UTC", List.of("Funday"), null, null, null).problem()).contains("isn't a day");
        assertThat(new WorkingHours("UTC", null, "18:00", "09:00", null).problem()).contains("end after it starts");
        assertThat(new WorkingHours("UTC", null, null, null, List.of("25/12/2026")).problem()).contains("yyyy-mm-dd");
        assertThat(india.problem()).isNull();
    }

    @Test
    void anAppWithWorkingHoursSetsDueTimesInWorkingTime() throws Exception {
        Path dir = SampleApp.copy(tmp.resolve("app"));
        CheckerTest.replace(dir.resolve("app.yaml"), "admins: [Admins]", "admins: [Admins]\nworking_hours:\n  time_zone: Asia/Kolkata\n  from: \"09:00\"\n  to: \"18:00\"\n");
        CheckerTest.replace(dir.resolve("tasks/proposal-intake.yaml"), "assigned_to: group:Requesters", "assigned_to: group:Requesters\ndue_in: 4h");
        var r = Checker.check(dir);
        assertThat(r.ok()).as(r.problems().toString()).isTrue();
        assertThat(AppDiff.compare(SampleApp.load(), r.app()).changes()).extracting(AppDiff.Change::sentence)
                .anyMatch(s -> s.startsWith("Due times count working time"));

        Clock friday5pm = Clock.fixed(at("2026-12-18T17:00"), ZoneId.of("UTC"));
        var c = new Engine(r.app(), friday5pm).start("c1", 1, 1, SampleApp.users().get("asha"), Outcome.empty());
        assertThat(c.openRunFor("proposal_intake").orElseThrow().dueAt).isEqualTo(at("2026-12-21T12:00"));

        CheckerTest.replace(dir.resolve("app.yaml"), "time_zone: Asia/Kolkata", "time_zone: Nowhere/Land");
        assertThat(Checker.check(dir).problems().toString()).contains("isn't a time zone");
    }
}
