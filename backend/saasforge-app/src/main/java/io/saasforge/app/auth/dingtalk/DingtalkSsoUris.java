package io.saasforge.app.auth.dingtalk;
import java.net.URI;
import java.util.Objects;
public final class DingtalkSsoUris {
    private DingtalkSsoUris() { }
    public static URI endpoint(URI uri, boolean scan) {
        Objects.requireNonNull(uri, "Configured SSO URI required");
        boolean loopback = "localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()) || "[::1]".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getPath() == null
                || !"https".equalsIgnoreCase(uri.getScheme()) && !("http".equalsIgnoreCase(uri.getScheme()) && loopback)
                || uri.getPort() == 0 || uri.getPort() > 65535
                || uri.getFragment() != null && (!scan || !"/login".equals(uri.getFragment()))
                || !uri.normalize().equals(uri)) { throw new IllegalArgumentException("Configured SSO endpoints require HTTPS, fixed paths and no query credentials"); }
        return uri;
    }
    public static String origin(URI uri) {
        String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port == -1 || scheme.equals("https") && port == 443 || scheme.equals("http") && port == 80;
        return scheme + "://" + uri.getHost().toLowerCase(java.util.Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }
}
