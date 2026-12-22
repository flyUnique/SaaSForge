package io.saasforge.common.http;

import java.net.URI;
import java.util.Locale;

/** Canonical HTTPS origin identity without resolving a host or retaining path/query secrets. */
public final class HttpsOrigins {
    private HttpsOrigins() {
    }

    /** Registration must name an origin itself; request paths and query values are never authorization input. */
    public static String requireOrigin(URI uri) {
        String origin = canonical(uri);
        if (uri.getRawQuery() != null || uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !"/".equals(uri.getRawPath())) {
            throw new IllegalArgumentException("HTTPS_ORIGIN_ONLY_REQUIRED");
        }
        return origin;
    }

    public static String canonical(URI uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque()
                || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getPort() < -1 || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("HTTPS_ORIGIN_INVALID");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) throw new IllegalArgumentException("HTTPS_ORIGIN_INVALID");
        return "https://" + host + ":" + (uri.getPort() == -1 ? 443 : uri.getPort());
    }
}
