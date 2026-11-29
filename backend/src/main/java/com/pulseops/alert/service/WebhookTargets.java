package com.pulseops.alert.service;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

import com.pulseops.common.error.ApiException;

/**
 * Validation of notification targets. Webhook URLs are checked when saved (scheme, host) and
 * again before every delivery (resolved addresses), so a tenant cannot make PulseOps call
 * loopback, private or cloud-metadata addresses (SSRF) unless an operator allows it for a
 * self-hosted install.
 */
public final class WebhookTargets {

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,253}\\.[^\\s@]{2,63}$");

    private WebhookTargets() {
    }

    public static String validateEmail(String address) {
        String a = address == null ? "" : address.trim();
        if (!EMAIL.matcher(a).matches()) {
            throw ApiException.badRequest("INVALID_TARGET", "Enter a valid email address");
        }
        return a;
    }

    /** Syntax and scheme; addresses are checked at delivery time. */
    public static URI validateUrl(String url, boolean allowHttp) {
        URI uri;
        try {
            uri = new URI(url == null ? "" : url.trim());
        } catch (URISyntaxException e) {
            throw ApiException.badRequest("INVALID_TARGET", "Enter a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(allowHttp && scheme.equals("http"))) {
            throw ApiException.badRequest("INVALID_TARGET",
                    allowHttp ? "The URL must start with https:// or http://" : "The URL must start with https://");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw ApiException.badRequest("INVALID_TARGET", "The URL needs a host name");
        }
        if (uri.getRawUserInfo() != null) {
            throw ApiException.badRequest("INVALID_TARGET", "Put credentials in the path or query, not before the host");
        }
        return uri;
    }

    /** Throws when the host resolves to an address PulseOps must not call. */
    public static void checkResolvable(URI uri, boolean allowPrivate) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(uri.getHost());
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Host not found: " + uri.getHost());
        }
        if (allowPrivate) {
            return;
        }
        for (InetAddress a : addresses) {
            if (isInternal(a)) {
                throw new IllegalStateException("Blocked: " + uri.getHost() + " resolves to an internal address");
            }
        }
    }

    static boolean isInternal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return first == 0 || (first == 100 && second >= 64 && second <= 127) // carrier-grade NAT
                    || (first == 192 && second == 0 && (b[2] & 0xff) == 0) || first >= 240;
        }
        if (a instanceof Inet6Address) {
            return (b[0] & 0xfe) == 0xfc; // unique local fc00::/7
        }
        return false;
    }

    /** What the API shows for a URL: scheme and host only, since paths often carry secrets. */
    public static String mask(String url) {
        try {
            URI uri = new URI(url);
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + "/…";
        } catch (URISyntaxException | RuntimeException e) {
            return "(hidden)";
        }
    }
}
