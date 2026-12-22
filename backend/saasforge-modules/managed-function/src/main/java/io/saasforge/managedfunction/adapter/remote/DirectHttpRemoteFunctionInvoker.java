package io.saasforge.managedfunction.adapter.remote;

import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionEndpointValidator;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;

public final class DirectHttpRemoteFunctionInvoker implements RemoteFunctionInvoker {

    private static final Logger log = LoggerFactory.getLogger(DirectHttpRemoteFunctionInvoker.class);
    private static final int MAX_RESPONSE_BODY_BYTES = 1024 * 1024;

    private final HttpClient httpClient;
    private final okhttp3.OkHttpClient managedTransport;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;
    private final ManagedFunctionEndpointValidator endpointValidator;

    public DirectHttpRemoteFunctionInvoker(
            HttpClient httpClient,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ManagedFunctionEndpointValidator endpointValidator
    ) {
        this(httpClient, envelopeCodec, endpointValidator, new okhttp3.OkHttpClient());
    }

    public DirectHttpRemoteFunctionInvoker(HttpClient httpClient, ManagedFunctionEnvelopeCodec envelopeCodec,
            ManagedFunctionEndpointValidator endpointValidator, okhttp3.OkHttpClient managedTransport) {
        this.managedTransport = Objects.requireNonNull(managedTransport, "managedTransport must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        if (httpClient.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("direct HTTP client must not follow redirects");
        }
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
        this.endpointValidator = Objects.requireNonNull(endpointValidator, "endpointValidator must not be null");
    }

    @Override
    public ManagedFunctionTransport transport() {
        return ManagedFunctionTransport.DIRECT_HTTP;
    }

    @Override
    public ManagedFunctionInvocationOutcome invoke(
            ManagedFunctionTargetSnapshot target,
            byte[] encodedEnvelope,
            boolean async,
            ManagedFunctionTransportHeaders headers
    ) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(encodedEnvelope, "encodedEnvelope must not be null");
        Objects.requireNonNull(headers, "headers must not be null");
        try {
            endpointValidator.validate(target.endpoint());
        } catch (RuntimeException exception) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "DIRECT_HTTP_ENDPOINT_REJECTED",
                    "direct HTTP invocation endpoint is not allowed"
            );
        }
        final HttpRequest httpRequest;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target.endpoint())
                    .timeout(target.timeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(encodedEnvelope));
            headers.traceparent().ifPresent(traceparent -> builder.header("traceparent", traceparent));
            headers.authorizationFor(target.endpoint()).ifPresent(authorization -> builder.header("Authorization", authorization));
            headers.sessionAffinityFor(target).ifPresent(
                    affinity -> builder.header(affinity.name(), affinity.value()));
            httpRequest = builder.build();
        } catch (RuntimeException exception) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "DIRECT_HTTP_CONFIGURATION_FAILED", "direct HTTP invocation could not be configured");
        }
        if (headers.bearerGrant().isPresent()) {
            if (async) return new ManagedFunctionInvocationOutcome.Rejected(
                    "DIRECT_HTTP_CONFIGURATION_FAILED", "managed runtime requires a synchronous target");
            return invokeManaged(target, httpRequest, encodedEnvelope, headers.bearerGrant().orElseThrow());
        }
        try {
            if (async) {
                return invokeAsync(httpRequest, target.code());
            }
            HttpResponse<InputStream> response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofInputStream()
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                close(response.body());
                if (response.statusCode() >= 400 && response.statusCode() < 500) {
                    return new ManagedFunctionInvocationOutcome.Rejected(
                            "DIRECT_HTTP_RESPONSE_REJECTED",
                            "direct HTTP invocation was rejected: httpStatus=" + response.statusCode());
                }
                return uncertain("httpStatus=" + response.statusCode(), target.code(), response.statusCode(), null);
            }
            try (InputStream body = response.body()) {
                if (body == null) {
                    return uncertain("responseBodyMissing", target.code(), response.statusCode(), null);
                }
                byte[] responseBody = body.readNBytes(MAX_RESPONSE_BODY_BYTES + 1);
                if (responseBody.length > MAX_RESPONSE_BODY_BYTES) {
                    return new ManagedFunctionInvocationOutcome.Rejected(
                            "DIRECT_HTTP_RESPONSE_TOO_LARGE",
                            "direct HTTP invocation response exceeds the allowed size"
                    );
                }
                return new ManagedFunctionInvocationOutcome.Completed(envelopeCodec.decodeResult(responseBody));
            } catch (RuntimeException exception) {
                return uncertain("resultEnvelopeDecodeFailed", target.code(), response.statusCode(), exception);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return uncertain("interrupted", target.code(), null, exception);
        } catch (IOException exception) {
            return uncertain(exception.getClass().getSimpleName(), target.code(), null, exception);
        }
    }

    private ManagedFunctionInvocationOutcome invokeManaged(ManagedFunctionTargetSnapshot target, HttpRequest logical,
            byte[] envelope, ManagedFunctionTransportHeaders.BearerGrant grant) {
        long timeout = Math.min(target.timeout().toMillis(), grant.remaining().toMillis());
        if (timeout < 1) return new ManagedFunctionInvocationOutcome.Rejected(
                "DIRECT_HTTP_CREDENTIAL_EXPIRED", "direct HTTP authorization has expired");
        var sent = new java.util.concurrent.atomic.AtomicBoolean();
        var client = managedTransport.newBuilder()
                .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(timeout, java.util.concurrent.TimeUnit.MILLISECONDS)
                .addNetworkInterceptor(chain -> {
                    var wire = chain.request();
                    if (!"POST".equals(wire.method()) || !wire.url().equals(okhttp3.HttpUrl.get(logical.uri()))
                            || !sent.compareAndSet(false, true)) throw new IOException("DIRECT_HTTP_DISPATCH_DENIED");
                    try {
                        grant.dispatch();
                    } catch (RuntimeException refused) {
                        sent.set(false);
                        throw refused;
                    }
                    return chain.proceed(wire);
                }).build();
        var request = new okhttp3.Request.Builder().url(logical.uri().toString())
                .post(okhttp3.RequestBody.create(okhttp3.MediaType.get("application/json"), envelope));
        logical.headers().map().forEach((name, values) -> values.forEach(value -> request.addHeader(name, value)));
        try (var response = client.newCall(request.build()).execute()) {
            int status = response.code();
            if (status >= 400 && status < 500) return new ManagedFunctionInvocationOutcome.Rejected(
                    "DIRECT_HTTP_RESPONSE_REJECTED", "direct HTTP invocation was rejected: httpStatus=" + status);
            if (!response.isSuccessful()) return uncertain("httpStatus=" + status, target.code(), status, null);
            byte[] body = response.peekBody(MAX_RESPONSE_BODY_BYTES + 1L).bytes();
            if (body.length > MAX_RESPONSE_BODY_BYTES) return uncertain("responseTooLarge", target.code(), status, null);
            grant.requireNoEcho(new String(body, java.nio.charset.StandardCharsets.UTF_8));
            var decoded = envelopeCodec.decodeResult(body);
            grant.requireNoEcho(String.valueOf(decoded));
            return new ManagedFunctionInvocationOutcome.Completed(decoded);
        } catch (RuntimeException | IOException failure) {
            if (sent.get()) return uncertain("managedRuntimeEffectUnconfirmed", target.code(), null, failure);
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "DIRECT_HTTP_DISPATCH_DENIED", "direct HTTP dispatch was refused");
        }
    }

    private ManagedFunctionInvocationOutcome invokeAsync(
            HttpRequest request,
            String targetCode
    ) throws IOException, InterruptedException {
        HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            if (response.statusCode() >= 400 && response.statusCode() < 500) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "DIRECT_HTTP_RESPONSE_REJECTED",
                        "direct HTTP invocation was rejected: httpStatus=" + response.statusCode()
                );
            }
            return uncertain("httpStatus=" + response.statusCode(), targetCode, response.statusCode(), null);
        }
        return new ManagedFunctionInvocationOutcome.Accepted(
                response.headers().firstValue("X-Request-Id").orElse(null)
        );
    }

    private static void close(InputStream body) {
        if (body == null) {
            return;
        }
        try {
            body.close();
        } catch (IOException exception) {
            log.debug("failed to close direct HTTP response body", exception);
        }
    }

    private static ManagedFunctionInvocationOutcome.AcceptanceUnknown uncertain(
            String diagnostic,
            String targetCode,
            Integer httpStatus,
            Exception exception
    ) {
        log.warn(
                "direct HTTP invocation response was uncertain: targetCode={} httpStatus={} diagnostic={} exceptionType={}",
                targetCode,
                httpStatus,
                diagnostic,
                exception == null ? null : exception.getClass().getName()
        );
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "direct HTTP invocation response was uncertain: " + diagnostic);
    }
}
