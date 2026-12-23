package io.workflowgod.server.notify;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The start-up warning about email links that only work on the server's own computer. */
class EmailLinksTest {

    @Test
    void linksToThisComputerAreSpotted() {
        assertThat(EmailChannel.pointsAtThisComputer("http://localhost:5173")).isTrue();
        assertThat(EmailChannel.pointsAtThisComputer("HTTP://LOCALHOST")).isTrue();
        assertThat(EmailChannel.pointsAtThisComputer("http://127.0.0.1:8080")).isTrue();
        assertThat(EmailChannel.pointsAtThisComputer("http://[::1]:5173")).isTrue();
        assertThat(EmailChannel.pointsAtThisComputer("https://workflows.acme.example")).isFalse();
        assertThat(EmailChannel.pointsAtThisComputer("https://localhost-proxy.acme.example")).isFalse();
    }
}
