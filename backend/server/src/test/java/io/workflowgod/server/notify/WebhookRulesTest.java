package io.workflowgod.server.notify;

import io.workflowgod.core.engine.EngineException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookRulesTest {

    private final Webhooks strict = new Webhooks(null, null, null, null, new WebhookProperties(false, false), null);

    @Test
    void onlyHttpsOutsideYourOwnNetwork() {
        assertThatThrownBy(() -> strict.checkUrl("http://example.com/hook")).isInstanceOf(EngineException.class).hasMessageContaining("https");
        assertThatThrownBy(() -> strict.checkUrl("https://127.0.0.1/hook")).isInstanceOf(EngineException.class).hasMessageContaining("inside your own network");
        assertThatThrownBy(() -> strict.checkUrl("https://10.1.2.3/hook")).isInstanceOf(EngineException.class);
        assertThatThrownBy(() -> strict.checkUrl("https://169.254.169.254/latest")).isInstanceOf(EngineException.class);
        assertThatThrownBy(() -> strict.checkUrl("https://user:pw@example.com/hook")).isInstanceOf(EngineException.class);
        assertThatThrownBy(() -> strict.checkUrl("ftp://example.com")).isInstanceOf(EngineException.class);
        assertThatThrownBy(() -> strict.checkUrl("not a url")).isInstanceOf(EngineException.class);
    }

    @Test
    void knowsWhichAddressesAreInternal() throws Exception {
        for (String a : new String[]{"127.0.0.1", "10.0.0.5", "172.16.3.4", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1"}) {
            assertThat(Webhooks.internal(InetAddress.getByName(a))).as(a).isTrue();
        }
        for (String a : new String[]{"8.8.8.8", "1.1.1.1", "2606:4700:4700::1111"}) {
            assertThat(Webhooks.internal(InetAddress.getByName(a))).as(a).isFalse();
        }
    }

    @Test
    void signaturesAreHmacSha256() {
        // Known answer: HMAC-SHA256("key", "The quick brown fox jumps over the lazy dog")
        assertThat(Webhooks.sign("key", "The quick brown fox jumps over the lazy dog"))
                .isEqualTo("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
    }
}
