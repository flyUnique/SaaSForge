package io.saasforge.sandbox.e2b;

import java.net.URI;
import java.util.Objects;

public final class E2bEndpointResolver {

    public static final int ENVD_PORT = 49983;

    private final URI controlBaseUri;

    public E2bEndpointResolver(URI controlBaseUri) {
        this.controlBaseUri = normalize(Objects.requireNonNull(controlBaseUri, "controlBaseUri must not be null"));
    }

    public URI controlBaseUri() {
        return controlBaseUri;
    }

    public URI sandboxes() {
        return control("/sandboxes");
    }

    public URI sandbox(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId"));
    }

    public URI connect(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/connect");
    }

    public URI timeout(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/timeout");
    }

    public URI pause(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/pause");
    }

    public URI network(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/network");
    }

    public URI snapshots(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/snapshots");
    }

    public URI metrics(String sandboxId) {
        return control("/sandboxes/" + segment(sandboxId, "sandboxId") + "/metrics");
    }

    public URI listV2() {
        return control("/v2/sandboxes");
    }

    public URI envd(String sandboxId, String domain, String path) {
        String cleanSandboxId = segment(sandboxId, "sandboxId");
        String cleanDomain = domain(domain);
        String cleanPath = absolutePath(path);
        return URI.create("https://" + ENVD_PORT + "-" + cleanSandboxId + "." + cleanDomain + cleanPath);
    }

    public URI traffic(String sandboxId, String domain, int port, String path) {
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("port must be valid");
        }
        String cleanSandboxId = segment(sandboxId, "sandboxId");
        String cleanDomain = domain(domain);
        return URI.create("https://" + port + "-" + cleanSandboxId + "." + cleanDomain + absolutePath(path));
    }

    private URI control(String path) {
        return controlBaseUri.resolve(absolutePath(path).substring(1));
    }

    private static URI normalize(URI uri) {
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new IllegalArgumentException("controlBaseUri must be absolute and include a host");
        }
        String value = uri.toString();
        if (!value.endsWith("/")) {
            value += "/";
        }
        return URI.create(value);
    }

    private static String absolutePath(String path) {
        if (path == null || path.isBlank() || !path.startsWith("/") || path.contains("..")) {
            throw new IllegalArgumentException("path must be an absolute canonical path");
        }
        return path;
    }

    private static String segment(String value, String name) {
        if (value == null || value.isBlank() || !value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException(name + " must be a safe URI segment");
        }
        return value;
    }

    private static String domain(String value) {
        if (value == null || value.isBlank()
                || !value.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,253}[A-Za-z0-9]")) {
            throw new IllegalArgumentException("domain must be a safe DNS name");
        }
        return value.toLowerCase(java.util.Locale.ROOT);
    }
}
