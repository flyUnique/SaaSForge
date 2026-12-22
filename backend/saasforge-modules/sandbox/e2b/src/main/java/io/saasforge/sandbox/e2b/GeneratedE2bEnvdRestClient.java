package io.saasforge.sandbox.e2b;

import io.saasforge.common.http.BoundedHttpResponseBodies;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

public final class GeneratedE2bEnvdRestClient implements E2bEnvdRestClient {

    private final HttpClient httpClient;
    private final Duration requestTimeout;
    private final int maxMessageBytes;
    private final Clock clock;
    private final boolean allowInsecureHttpForTests;

    public GeneratedE2bEnvdRestClient(
            Duration requestTimeout,
            int maxMessageBytes,
            Clock clock,
            boolean allowInsecureHttpForTests
    ) {
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        if (maxMessageBytes <= 0) {
            throw new IllegalArgumentException("maxMessageBytes must be positive");
        }
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(requestTimeout)
                .build();
        this.requestTimeout = requestTimeout;
        this.maxMessageBytes = maxMessageBytes;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.allowInsecureHttpForTests = allowInsecureHttpForTests;
    }

    @Override
    public byte[] read(E2bConnectRpcTransport.Endpoint endpoint, String path, Instant deadline) {
        URI uri = filesUri(endpoint, path);
        HttpRequest request = request(endpoint, uri, deadline)
                .header("Accept", "application/octet-stream")
                .GET()
                .build();
        return exchange(request, false);
    }

    @Override
    public void write(
            E2bConnectRpcTransport.Endpoint endpoint,
            String path,
            byte[] bytes,
            Instant deadline
    ) {
        Objects.requireNonNull(bytes, "bytes must not be null");
        if (bytes.length > maxMessageBytes) {
            throw new IllegalArgumentException("file content exceeds the message size limit");
        }
        URI uri = filesUri(endpoint, path);
        HttpRequest request = request(endpoint, uri, deadline)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        exchange(request, true);
    }

    @Override
    public boolean health(E2bConnectRpcTransport.Endpoint endpoint, Instant deadline) {
        URI uri = origin(endpoint).resolve("/health");
        HttpRequest request = request(endpoint, uri, deadline).GET().build();
        exchange(request, false);
        return true;
    }

    private HttpRequest.Builder request(
            E2bConnectRpcTransport.Endpoint endpoint,
            URI uri,
            Instant deadline
    ) {
        return HttpRequest.newBuilder(uri)
                .timeout(operationTimeout(deadline))
                .header("X-Access-Token", endpoint.accessToken())
                .header("E2B-Traffic-Access-Token", endpoint.trafficToken())
                .header("E2b-Sandbox-Id", endpoint.sandboxId())
                .header("E2b-Sandbox-Port", Integer.toString(E2bEndpointResolver.ENVD_PORT));
    }

    private byte[] exchange(HttpRequest request, boolean mutating) {
        HttpResponse<byte[]> response;
        var responseStatus = new AtomicInteger();
        var boundedBody = BoundedHttpResponseBodies.bytes(maxMessageBytes);
        try {
            response = httpClient.send(request, info -> {
                responseStatus.set(info.statusCode());
                return boundedBody.apply(info);
            });
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new E2bDataPlaneException("E2B envd request was interrupted", exception, mutating);
        } catch (IOException exception) {
            if (BoundedHttpResponseBodies.exceedsBudget(exception)) {
                int status = responseStatus.get();
                if (!isSuccess(status)) throw httpFailure(status);
                throw responseTooLarge();
            }
            throw new E2bDataPlaneException("E2B envd request did not receive an authoritative response",
                    exception, mutating);
        }
        if (!isSuccess(response.statusCode())) {
            throw httpFailure(response.statusCode());
        }
        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        if (contentLength > maxMessageBytes) throw responseTooLarge();
        return response.body();
    }

    private static boolean isSuccess(int status) {
        return status >= 200 && status < 300;
    }

    private static E2bDataPlaneException httpFailure(int status) {
        return new E2bDataPlaneException("E2B envd request failed", status, "http_" + status, false);
    }

    private static E2bDataPlaneException responseTooLarge() {
        return new E2bDataPlaneException("E2B envd response exceeds the message size limit", 0, "protocol_error", false);
    }

    private URI filesUri(E2bConnectRpcTransport.Endpoint endpoint, String path) {
        if (path == null || path.isBlank() || !path.startsWith("/")
                || path.contains("/../") || path.endsWith("/..")) {
            throw new IllegalArgumentException("path must be an absolute canonical workspace path");
        }
        return URI.create(origin(endpoint) + "/files?path="
                + URLEncoder.encode(path, StandardCharsets.UTF_8));
    }

    private URI origin(E2bConnectRpcTransport.Endpoint endpoint) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        URI baseUri = endpoint.baseUri();
        String scheme = baseUri.getScheme().toLowerCase(Locale.ROOT);
        boolean loopback = "127.0.0.1".equals(baseUri.getHost()) || "localhost".equals(baseUri.getHost());
        if (!"https".equals(scheme) && !(allowInsecureHttpForTests && "http".equals(scheme) && loopback)) {
            throw new IllegalArgumentException("E2B data-plane endpoint must use HTTPS");
        }
        String expectedPrefix = E2bEndpointResolver.ENVD_PORT + "-"
                + endpoint.sandboxId().toLowerCase(Locale.ROOT) + ".";
        if ("https".equals(scheme)
                && !baseUri.getHost().toLowerCase(Locale.ROOT).startsWith(expectedPrefix)) {
            throw new IllegalArgumentException("E2B data-plane endpoint does not belong to the sandbox");
        }
        return URI.create(baseUri.getScheme() + "://" + baseUri.getAuthority());
    }

    private Duration operationTimeout(Instant deadline) {
        Objects.requireNonNull(deadline, "deadline must not be null");
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw new E2bDataPlaneException("E2B envd operation deadline has expired", 0,
                    "deadline_exceeded", false);
        }
        return remaining.compareTo(requestTimeout) < 0 ? remaining : requestTimeout;
    }
}
