package io.saasforge.app.auth.external;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

public final class ExternalLoginUris {
    private ExternalLoginUris() {
    }

    public static URI endpoint(URI uri, boolean allowLoginFragment) {
        Objects.requireNonNull(uri, "Configured external login URI required");
        boolean loopback = "localhost".equalsIgnoreCase(uri.getHost())
                || "127.0.0.1".equals(uri.getHost()) || "[::1]".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getPath() == null
                || !("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()) && loopback)
                || uri.getPort() == 0 || uri.getPort() > 65535
                || uri.getFragment() != null && (!allowLoginFragment || !"/login".equals(uri.getFragment()))
                || !uri.normalize().equals(uri)) {
            throw new IllegalArgumentException("Configured external login URI requires HTTPS, a fixed path and no query credentials");
        }
        return uri;
    }

    public static String origin(URI uri) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port == -1 || "https".equals(scheme) && port == 443 || "http".equals(scheme) && port == 80;
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }
}
