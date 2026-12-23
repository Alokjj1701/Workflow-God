package io.workflowgod.server;

import io.workflowgod.server.auth.Passwords;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordsTest {

    @Test
    void easyPasswordsAreRefusedInPlainWords() {
        assertThat(Passwords.problem("short1")).contains("at least 10");
        assertThat(Passwords.problem("onlyletterslong")).contains("Mix letters");
        assertThat(Passwords.problem("Password123!")).contains("too easy");
        assertThat(Passwords.problem("P@ssw0rd2027")).contains("too easy");
        assertThat(Passwords.problem("qwerty123456")).contains("too easy");
        assertThat(Passwords.problem("a1234567890!")).contains("too easy");
        assertThat(Passwords.problem("abab1212abab")).contains("too easy");
        assertThat(Passwords.problem("Welcome@2027")).contains("too easy");
    }

    @Test
    void goodPasswordsPass() {
        assertThat(Passwords.problem("A-much-better-one-9")).isNull();
        assertThat(Passwords.problem("Test-User-2027")).isNull();
        assertThat(Passwords.problem("blue-lantern-river-7")).isNull();
        assertThat(Passwords.problem(Passwords.random())).isNull();
    }

    @Test
    void yourOwnNameOrIdIsRefused() {
        assertThat(Passwords.problem("priya.shah-2027", "priya.shah", "Priya Shah")).contains("name or user id");
        assertThat(Passwords.problem("Shah-garden-77", "pshah", "Priya Shah")).contains("name or user id");
        assertThat(Passwords.problem("blue-lantern-river-7", "priya.shah", "Priya Shah")).isNull();
    }
}
