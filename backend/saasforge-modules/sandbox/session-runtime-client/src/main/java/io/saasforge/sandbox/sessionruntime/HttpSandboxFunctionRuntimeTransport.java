package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

public final class HttpSandboxFunctionRuntimeTransport implements SandboxFunctionRuntimeTransport {

    public static final int DEFAULT_MAX_RESPONSE_BODY_BYTES = 4 * 1024 * 1024;

    private final HttpClient httpClient;
    private final SandboxFunctionRuntimeAccess access;
    private final Clock clock;
    private final int maxResponseBodyBytes;

    public HttpSandboxFunctionRuntimeTransport(SandboxFunctionRuntimeAccess access) {
        this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                access, Clock.systemUTC(), DEFAULT_MAX_RESPONSE_BODY_BYTES);
    }

    public HttpSandboxFunctionRuntimeTransport(
            SandboxFunctionRuntimeAccess access,
            Clock clock,
            int maxResponseBodyBytes
    ) {
        this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                access, clock, maxResponseBodyBytes);
    }

    HttpSandboxFunctionRuntimeTransport(
            HttpClient httpClient,
            SandboxFunctionRuntimeAccess access,
            Clock clock,
            int maxResponseBodyBytes
    ) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.access = Objects.requireNonNull(access, "access must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (maxResponseBodyBytes <= 0 || maxResponseBodyBytes > 64 * 1024 * 1024) {
            throw new IllegalArgumentException("maxResponseBodyBytes is outside the allowed range");
        }
        this.maxResponseBodyBytes = maxResponseBodyBytes;
    }

    @Override
    public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
        Objects.requireNonNull(call, "call must not be null");
        Duration remaining = Duration.between(clock.instant(), call.deadline());
        if (remaining.isZero() || remaining.isNegative()) {
            throw new SandboxProtocolException("sandbox runtime call deadline has expired");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(access.endpoint())
                .timeout(remaining)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(call.body()));
        access.headers().forEach(header -> builder.header(header.name(), header.sensitiveValue()));
        call.traceParent().ifPresent(value -> builder.header("traceparent", value));
        try {
            HttpResponse<InputStream> response = httpClient.send(
                    builder.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            access.requireSameEndpoint(response.uri());
            if (response.statusCode() >= 300 && response.statusCode() < 400) {
                closeQuietly(response.body());
                throw new SandboxProtocolException("sandbox runtime redirect is forbidden");
            }
            long declaredLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
            if (declaredLength > maxResponseBodyBytes) {
                closeQuietly(response.body());
                throw new SandboxProtocolException("sandbox runtime response body exceeds the limit");
            }
            byte[] body;
            try (InputStream input = response.body()) {
                body = input.readNBytes(maxResponseBodyBytes + 1);
            }
            if (body.length > maxResponseBodyBytes) {
                throw new SandboxProtocolException("sandbox runtime response body exceeds the limit");
            }
            return new SandboxFunctionRuntimeExchange(response.statusCode(), body, response.uri());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw transportFailure("sandbox runtime call was interrupted", exception);
        } catch (IOException exception) {
            throw transportFailure("sandbox runtime response is unknown", exception);
        }
    }

    @Override
    public String endpointBindingDigest() {
        return access.bindingDigest();
    }

    private static SandboxException transportFailure(String message, Exception cause) {
        return new SandboxException(new SandboxError(
                "SANDBOX_RUNTIME_TRANSPORT_UNKNOWN",
                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                message,
                false), cause);
    }

    private static void closeQuietly(InputStream input) {
        try {
            input.close();
        } catch (IOException ignored) {
        }
    }
}
