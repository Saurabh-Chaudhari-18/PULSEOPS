package com.pulseops.common.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.ratelimit.FixedWindowRateLimiter;
import com.pulseops.common.security.CurrentUser;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits for the web API (Phase 17, ADR-029): a maximum request body (declared or streamed)
 * and a per-user request rate. Ingestion endpoints have their own limits and are excluded;
 * authentication endpoints have stricter per-IP limits of their own.
 *
 * Registered after authentication (see SecurityConfig), so the rate limit is keyed by the
 * authenticated user, never by a value the client chooses.
 */
public class ApiLimitsFilter extends OncePerRequestFilter {

    private final int maxBytes;
    private final FixedWindowRateLimiter perUser;

    public ApiLimitsFilter(PulseOpsProperties props) {
        this(props.security().maxRequestBytes(), props.security().apiRequestsPerMinute());
    }

    ApiLimitsFilter(int maxBytes, int requestsPerMinute) {
        this.maxBytes = maxBytes;
        this.perUser = new FixedWindowRateLimiter(requestsPerMinute, Duration.ofMinutes(1));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.startsWith("/api/v1/ingest");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long declared = request.getContentLengthLong();
        if (declared > maxBytes) {
            reject(response, 413, "PAYLOAD_TOO_LARGE", "The request body is larger than " + maxBytes + " bytes");
            return;
        }
        UUID user = CurrentUser.idOrNull();
        if (user != null && !perUser.tryAcquire(user.toString())) {
            response.setHeader("Retry-After", "60");
            reject(response, 429, "RATE_LIMITED", "Too many requests. Wait a minute and try again.");
            return;
        }
        chain.doFilter(declared < 0 ? new LimitedRequest(request, maxBytes) : request, response);
    }

    private static void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getOutputStream().write(("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}")
                .getBytes(StandardCharsets.UTF_8));
    }

    /** Counts bytes of a body without Content-Length (chunked) and fails past the limit. */
    static final class LimitedRequest extends HttpServletRequestWrapper {
        private final int max;
        private ServletInputStream stream;

        LimitedRequest(HttpServletRequest request, int max) {
            super(request);
            this.max = max;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) {
                stream = new LimitedStream(super.getInputStream(), max);
            }
            return stream;
        }
    }

    static final class LimitedStream extends ServletInputStream {
        private final ServletInputStream in;
        private final int max;
        private long read;

        LimitedStream(ServletInputStream in, int max) {
            this.in = in;
            this.max = max;
        }

        private void count(long n) throws IOException {
            if (n > 0) {
                read += n;
                if (read > max) {
                    throw new IOException("Request body larger than " + max + " bytes");
                }
            }
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            count(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return in.isFinished();
        }

        @Override
        public boolean isReady() {
            return in.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }

    }
}
