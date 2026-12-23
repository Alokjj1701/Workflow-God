package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SsoGateTest {

    final SsoGate gate = new SsoGate(new SsoProperties("X-Forwarded-Email", "X-Forwarded-User", "10.1.0.0/16, 192.168.5.7, ::1", true, false));

    @Test
    void onlyTheProxyCanSayWhoSomeoneIs() {
        Map<String, String> h = Map.of("X-Forwarded-Email", "Priya.Shah@Example.com");
        assertThat(gate.identity("10.1.200.3", h::get)).isEqualTo("priya.shah@example.com");
        assertThat(gate.identity("192.168.5.7", h::get)).isEqualTo("priya.shah@example.com");
        assertThat(gate.identity("::1", h::get)).isEqualTo("priya.shah@example.com");
        assertThatThrownBy(() -> gate.identity("10.2.0.1", h::get)).isInstanceOf(EngineException.class).hasMessageContaining("only works through");
        assertThatThrownBy(() -> gate.identity("192.168.5.8", h::get)).hasMessageContaining("only works through");
        assertThatThrownBy(() -> gate.identity("10.1.0.9", Map.<String, String>of()::get)).hasMessageContaining("didn't say who you are");
        assertThat(gate.passwordLogin()).isFalse();
    }

    @Test
    void ssoNeedsTheProxyAddressesAndIsOffByDefault() {
        assertThatThrownBy(() -> new SsoGate(new SsoProperties("X-Email", null, "", null, null))).hasMessageContaining("trusted-proxies");
        assertThatThrownBy(() -> new SsoGate(new SsoProperties("X-Email", null, "proxy.example.com", null, null))).hasMessageContaining("isn't an address");
        SsoGate off = new SsoGate(new SsoProperties(null, null, null, null, null));
        assertThat(off.enabled()).isFalse();
        assertThat(off.passwordLogin()).isTrue();
        assertThatThrownBy(() -> off.identity("127.0.0.1", h -> "x")).hasMessageContaining("isn't set up");
    }
}
