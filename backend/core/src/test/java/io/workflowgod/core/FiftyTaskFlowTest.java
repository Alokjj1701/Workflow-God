package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.engine.CaseState;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.UserFile;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.core.replay.Autopilot;
import io.workflowgod.core.replay.MemoryCases;
import io.workflowgod.core.replay.ReplayRunner;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Walks a case through each 50-task sample app with every condition steered to "yes", so every
 * task runs at least once, sub-workflows included; then runs many cases with random answers.
 */
class FiftyTaskFlowTest {

    static Stream<Arguments> apps() {
        return Stream.of(
                Arguments.of("vendor-onboarding", "requesters", Map.of(
                        "region", "India", "data_access", "Customer data", "system_access", true, "estimated_annual_spend", 30_000_000,
                        "country_risk", "High", "security_risk", "High", "overall_risk_rating", "High", "dpa_required", true,
                        "line_items", List.of(
                                Map.of("item_description", "Laptops", "item_category", "Hardware", "item_quantity", 40, "item_unit_price", 85000),
                                Map.of("item_description", "Support", "item_category", "Services", "item_quantity", 1, "item_unit_price", 90000)))),
                Arguments.of("loan-origination", "relationshipmanagers", LoanOverrides.MAX_PATH));
    }

    static Path dir(String app) {
        return Path.of("../../apps").resolve(app).toAbsolutePath().normalize();
    }

    @ParameterizedTest
    @MethodSource("apps")
    void everyTaskRunsOnTheLongestPath(String appDir, String starter, Map<String, Object> overrides) throws Exception {
        LoadResult r = Checker.check(dir(appDir));
        assertThat(r.errors()).isEmpty();
        AppDefinition app = r.app();
        assertThat(app.tasks()).hasSize(50);
        Map<String, User> people = UserFile.load(dir(appDir).resolve("sample-users.yaml"));

        MemoryCases cases = new MemoryCases(new Engine(app, Clock.systemUTC()));
        CaseState root = cases.start(people.get(starter));
        Autopilot pilot = new Autopilot(cases, people, overrides, 7);
        String stuck = pilot.run(500);

        assertThat(stuck).isNull();
        assertThat(root.status).isEqualTo(CaseState.Status.COMPLETED);
        assertThat(new HashSet<>(pilot.worked())).containsExactlyInAnyOrderElementsOf(app.tasks().keySet());
        assertThat(cases.all().stream().filter(c -> c.parentId != null)).allMatch(c -> c.status == CaseState.Status.COMPLETED);
        assertThat(cases.all().size()).isGreaterThan(3);

        List<ReplayRunner.Result> saved = new ReplayRunner(app, people).runAll(dir(appDir));
        assertThat(saved).isNotEmpty().allSatisfy(t -> assertThat(t.passed()).as(t.name() + ": " + t.message()).isTrue());
    }

    @ParameterizedTest
    @MethodSource("apps")
    void manyCasesWithRandomAnswersAllFinish(String appDir, String starter, Map<String, Object> overrides) {
        AppDefinition app = Checker.check(dir(appDir)).app();
        Map<String, User> people = UserFile.load(dir(appDir).resolve("sample-users.yaml"));
        MemoryCases cases = new MemoryCases(new Engine(app, Clock.systemUTC()));
        for (int i = 0; i < 40; i++) {
            cases.start(people.get(starter));
        }
        String stuck = new Autopilot(cases, people, Map.of(), 42).run(20_000);
        assertThat(stuck).isNull();
        Set<CaseState.Status> statuses = new HashSet<>();
        cases.all().stream().filter(c -> c.parentId == null).forEach(c -> statuses.add(c.status));
        assertThat(statuses).containsOnly(CaseState.Status.COMPLETED);
    }
}
