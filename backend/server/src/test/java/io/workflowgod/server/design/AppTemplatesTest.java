package io.workflowgod.server.design;

import org.junit.jupiter.api.Test;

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
    void quotedTextIsSafeYaml() {
        assertThat(AppTemplates.quote("a: b # c\nd\\e")).isEqualTo("\"a: b # c\\nd\\\\e\"");
    }
}
