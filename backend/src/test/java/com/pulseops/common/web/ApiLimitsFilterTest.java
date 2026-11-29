package com.pulseops.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ApiLimitsFilterTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest get(String path) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", path);
        r.setRequestURI(path);
        return r;
    }

    private static MockHttpServletRequest request(String path, byte[] body) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", path);
        r.setRequestURI(path);
        if (body != null) {
            r.setContent(body);
        }
        return r;
    }

    @Test
    void declaredOversizedBodyIsRejectedWith413() throws Exception {
        ApiLimitsFilter filter = new ApiLimitsFilter(100, 10);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request("/api/v1/organizations", new byte[101]), response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("PAYLOAD_TOO_LARGE");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void ingestionIsLeftToItsOwnLimits() throws Exception {
        ApiLimitsFilter filter = new ApiLimitsFilter(100, 10);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request("/api/v1/ingest/events", new byte[500]), response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void eachUserGetsTheirOwnRateLimit() throws Exception {
        ApiLimitsFilter filter = new ApiLimitsFilter(1000, 3);
        UUID alice = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject(alice.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        int last = 0;
        for (int i = 0; i < 4; i++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(get("/api/v1/organizations"), response, new MockFilterChain());
            last = response.getStatus();
            if (i < 3) {
                assertThat(last).isEqualTo(200);
            }
        }
        assertThat(last).isEqualTo(429);
        Jwt bobJwt = Jwt.withTokenValue("t").header("alg", "HS256").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(bobJwt));
        MockHttpServletResponse bob = new MockHttpServletResponse();
        filter.doFilter(get("/api/v1/organizations"), bob, new MockFilterChain());
        assertThat(bob.getStatus()).isEqualTo(200);
    }

    @Test
    void streamedBodyBeyondTheLimitFailsWhileReading() throws Exception {
        MockHttpServletRequest raw = request("/api/v1/organizations", new byte[300]);
        ApiLimitsFilter.LimitedRequest limited = new ApiLimitsFilter.LimitedRequest(raw, 100);
        byte[] buffer = new byte[64];
        assertThatThrownBy(() -> {
            while (limited.getInputStream().read(buffer, 0, buffer.length) >= 0) {
                // keep reading
            }
        }).isInstanceOf(IOException.class).hasMessageContaining("larger than 100 bytes");
    }
}
