package io.workflowgod.server.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorsTest {

    private final ApiErrors errors = new ApiErrors();

    @Test
    void somethingUnexpectedGetsAPlainMessageAndAReference() {
        var r = errors.unexpected(new IllegalStateException("database exploded at line 42"));
        assertThat(r.getStatusCode().value()).isEqualTo(500);
        // The reference is random hex and can itself contain "42", so only the words before it are checked.
        String words = r.getBody().message().replaceAll("reference: [0-9a-f]{8}$", "");
        assertThat(words).startsWith("Something went wrong on our side").doesNotContain("database", "exploded", "line 42");
        assertThat(r.getBody().message()).containsPattern("reference: [0-9a-f]{8}$");
    }

    @Test
    void aBrowserThatClosedThePageIsNotAnError() {
        assertThat(errors.unexpected(new RuntimeException(new IOException("Broken pipe")))).isNull();
        assertThat(errors.unexpected(new IOException("Connection reset by peer"))).isNull();
    }
}
