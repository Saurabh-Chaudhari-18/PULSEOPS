package com.pulseops.alert.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;

import com.pulseops.common.error.ApiException;

import org.junit.jupiter.api.Test;

class WebhookTargetsTest {

    private static String urlProblem(String url, boolean allowHttp) {
        try {
            WebhookTargets.validateUrl(url, allowHttp);
            return null;
        } catch (ApiException e) {
            return e.getMessage();
        }
    }

    @Test
    void acceptsHttpsAndOnlyAllowedHttp() {
        assertThat(urlProblem("https://hooks.example.com/services/T0/B0/xyz", false)).isNull();
        assertThat(urlProblem("http://hooks.example.com/x", false)).isEqualTo("The URL must start with https://");
        assertThat(urlProblem("http://hooks.example.com/x", true)).isNull();
        assertThat(urlProblem("ftp://example.com", true)).isEqualTo("The URL must start with https:// or http://");
        assertThat(urlProblem("https://user:pw@example.com/x", false))
                .isEqualTo("Put credentials in the path or query, not before the host");
        assertThat(urlProblem("not a url", false)).isEqualTo("Enter a valid URL");
    }

    @Test
    void internalAddressesAreRecognised() throws Exception {
        for (String internal : new String[]{"127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254",
                "100.64.0.1", "0.0.0.0", "::1", "fc00::1", "fe80::1"}) {
            assertThat(WebhookTargets.isInternal(InetAddress.getByName(internal))).as(internal).isEqualTo(true);
        }
        assertThat(WebhookTargets.isInternal(InetAddress.getByName("93.184.216.34"))).isEqualTo(false);
        assertThat(WebhookTargets.isInternal(InetAddress.getByName("2606:4700::1111"))).isEqualTo(false);
    }

    @Test
    void loopbackTargetIsBlockedUnlessAllowed() {
        URI uri = URI.create("https://127.0.0.1/hook");
        String problem = null;
        try {
            WebhookTargets.checkResolvable(uri, false);
        } catch (IllegalStateException e) {
            problem = e.getMessage();
        }
        assertThat(problem).isEqualTo("Blocked: 127.0.0.1 resolves to an internal address");
        WebhookTargets.checkResolvable(uri, true);
    }

    @Test
    void masksPathsThatMayHoldSecrets() {
        assertThat(WebhookTargets.mask("https://hooks.slack.com/services/T000/B000/secret"))
                .isEqualTo("https://hooks.slack.com/…");
        assertThat(WebhookTargets.validateEmail(" ops@example.com ")).isEqualTo("ops@example.com");
    }
}
