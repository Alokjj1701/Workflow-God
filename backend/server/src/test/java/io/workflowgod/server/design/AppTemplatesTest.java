package io.workflowgod.server.design;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.replay.ReplayRunner;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AppTemplatesTest {

    @Test
    void renamingKeepsEverythingElseAndDropsAFoldedDescription() {
        String yaml = "key: vendor_onboarding_app\nname: Vendor onboarding\ndescription: A new supplier is requested,\n  checked and set up.\nstart: vendor_onboarding\n# a comment\nadmins: [OnboardingAdmins]\n";
        String out = AppTemplates.renameApp(yaml, "supplier_setup", "Supplier \"set-up\"", "Copied for the EU team");
        assertThat(out).contains("key: supplier_setup\n", "name: \"Supplier \\\"set-up\\\"\"\n", "description: \"Copied for the EU team\"\nstart: vendor_onboarding\n",
                "# a comment\n", "admins: [OnboardingAdmins]").doesNotContain("checked and set up");
    }

    @Test
    void everyStarterLoadsAndPassesItsChecks() throws Exception {
        for (AppTemplates.Starter st : AppTemplates.STARTERS) {
            var files = AppTemplates.renamed(AppTemplates.starter(st.id()), "my_" + st.id().replace('-', '_'), "My " + st.name(), "");
            assertThat(files).extracting(DesignService.DesignFile::path).contains("app.yaml", "groups.yaml", "workflows/main.yaml");
            Path dir = Files.createTempDirectory("wg-starter");
            for (var f : files) {
                Path to = dir.resolve(f.path());
                Files.createDirectories(to.getParent());
                Files.writeString(to, f.content());
            }
            var r = Checker.check(dir);
            assertThat(r.ok()).as(st.id() + ": " + r.problems()).isTrue();
            assertThat(r.app().app().key()).isEqualTo("my_" + st.id().replace('-', '_'));
            assertThat(r.app().app().description()).isNotBlank();
            var people = People.parse(Files.readString(dir.resolve(People.FILE)), r.app().groups().keySet());
            assertThat(people.problems()).as(st.id()).isEmpty();
            var runs = new ReplayRunner(r.app(), people.people()).runAll(dir);
            assertThat(runs).as(st.id() + " has walk-throughs").isNotEmpty();
            assertThat(runs).allSatisfy(t -> assertThat(t.passed()).as(st.id() + ": " + t.name() + " " + t.message()).isTrue());
        }
    }

    @Test
    void quotedTextIsSafeYaml() {
        assertThat(AppTemplates.quote("a: b # c\nd\\e")).isEqualTo("\"a: b # c\\nd\\\\e\"");
    }
}
