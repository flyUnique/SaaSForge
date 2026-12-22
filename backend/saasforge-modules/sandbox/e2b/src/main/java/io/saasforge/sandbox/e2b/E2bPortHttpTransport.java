package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxPortHttpResponse;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Internal transport; its target is derived from protected provider session material and a scoped lease. */
final class E2bPortHttpTransport {
    private final HttpClient client;
    private final Duration timeout;
    private final Clock clock;
    private final boolean allowInsecureHttpForTests;

    E2bPortHttpTransport(Duration timeout, Clock clock, boolean allowInsecureHttpForTests) {
        this.timeout = Objects.requireNonNull(timeout);
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("port request timeout must be positive");
        }
        this.clock = Objects.requireNonNull(clock);
        this.allowInsecureHttpForTests = allowInsecureHttpForTests;
        this.client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeout).build();
    }

    SandboxPortHttpResponse request(URI endpoint, String sandboxId, int port, String trafficToken,
                                   SandboxPortHttpRequest request, Instant deadline) {
        requireEndpoint(endpoint, sandboxId, port);
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw new E2bDataPlaneException("E2B port deadline expired before dispatch", 0, "deadline_exceeded", false);
        }
        Duration bounded = remaining.compareTo(timeout) < 0 ? remaining : timeout;
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint).timeout(bounded)
                .header("e2b-traffic-access-token", trafficToken)
                .method(request.method(), request.body().length == 0 ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(request.body()));
        request.headers().forEach(builder::header);
        var future = client.sendAsync(builder.build(), ignored -> new BoundedBody(request.maxResponseBytes()));
        try {
            HttpResponse<byte[]> response = future.get(bounded.toNanos(), TimeUnit.NANOSECONDS);
            if (response.statusCode() >= 300 && response.statusCode() < 400) {
                throw new E2bDataPlaneException("E2B port redirects are forbidden", response.statusCode(), "redirect", true);
            }
            var headers = new LinkedHashMap<String, String>();
            response.headers().map().forEach((name, values) -> {
                if (values.size() == 1) { headers.put(name, values.getFirst()); }
            });
            return new SandboxPortHttpResponse(response.statusCode(), headers, response.body()).validateFor(request);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw new E2bDataPlaneException("E2B port response deadline expired", 0, "deadline_exceeded", true);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new E2bDataPlaneException("E2B port request was interrupted", 0, "interrupted", true);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof E2bDataPlaneException failure) { throw failure; }
            throw new E2bDataPlaneException("E2B port request acceptance is unknown", 0, "transport_error", true);
        }
    }

    private void requireEndpoint(URI endpoint, String sandboxId, int port) {
        String host = endpoint.getHost();
        boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host);
        boolean testHttp = allowInsecureHttpForTests && loopback && "http".equals(endpoint.getScheme());
        if (host == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                || !testHttp && (!"https".equals(endpoint.getScheme()) || endpoint.getPort() != -1
                || !host.toLowerCase(Locale.ROOT).startsWith(port + "-" + sandboxId.toLowerCase(Locale.ROOT) + "."))) {
            throw new IllegalArgumentException("E2B port endpoint does not belong to the sandbox and lease");
        }
        SandboxPortHttpRequest.validatePath(endpoint.getRawPath()
                + (endpoint.getRawQuery() == null ? "" : "?" + endpoint.getRawQuery()));
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int maximum;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        private BoundedBody(int maximum) { this.maximum = maximum; }

        @Override
        public CompletionStage<byte[]> getBody() { return result; }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > maximum - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new E2bDataPlaneException(
                            "E2B port response exceeded the byte limit", 0, "response_too_large", true));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable throwable) { result.completeExceptionally(throwable); }

        @Override
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
