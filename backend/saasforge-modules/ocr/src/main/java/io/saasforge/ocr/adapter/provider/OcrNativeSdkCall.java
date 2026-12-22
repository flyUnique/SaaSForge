package io.saasforge.ocr.adapter.provider;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import okhttp3.OkHttpClient;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.Proxy;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

public final class OcrNativeSdkCall {
    private static final JsonMapper JSON = new JsonMapper();
    private final Target target;
    private final Duration timeout;
    private final Clock clock;
    private final OcrNativeCredentials credentials;
    private final OcrNativeCredentials.BindingIdentity bindingIdentity;

    public OcrNativeSdkCall(Target target, Duration timeout, Clock clock, OcrNativeCredentials credentials) {
        this(target, timeout, clock, credentials, null);
    }

    public OcrNativeSdkCall(Target target, Duration timeout, Clock clock, OcrNativeCredentials credentials,
            OcrNativeCredentials.BindingIdentity bindingIdentity) {
        this.target = Objects.requireNonNull(target);
        this.timeout = Objects.requireNonNull(timeout);
        this.clock = Objects.requireNonNull(clock);
        this.credentials = Objects.requireNonNull(credentials);
        this.bindingIdentity = bindingIdentity;
    }

    public void pinAcceptedJob(OcrNativeCredentials.AcceptedJob job) {
        try { credentials.pinAcceptedJob(target, job); }
        catch (OcrNativeCredentials.Denied rejected) { throw denied(); }
    }

    public java.util.Optional<OcrProviderResult> recover(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile) {
        try { return credentials.recover(new OcrNativeCredentials.Recovery(target, owner, profile, type)); }
        catch (OcrNativeCredentials.Denied rejected) { throw denied(); }
    }

    public void publishAcceptedJob(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Runnable publish) {
        try { credentials.publishAcceptedJob(new OcrNativeCredentials.Recovery(target, owner, profile, type), publish); }
        catch (OcrNativeCredentials.Denied rejected) { throw denied(); }
    }

    public void settleArtifact(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Long artifactId) {
        try { credentials.settleArtifact(new OcrNativeCredentials.Recovery(target, owner, profile, type), artifactId); }
        catch (OcrNativeCredentials.Denied rejected) { throw denied(); }
    }

    public OcrProviderResult execute(OcrProviderRequest request, Function<Dispatch, OcrProviderResult> action) {
        try {
            var owner = request.attempt();
            Instant now = clock.instant();
            if (owner == null || owner.deadline() == null || !now.isBefore(owner.deadline())) throw denied();
            Instant ownerDeadline = earlier(owner.deadline(), now.plus(timeout));
            return credentials.use(new OcrNativeCredentials.Request(target, owner, request.executionProfile(),
                    request.recognitionType(), timeout, OcrNativeCredentials.sourceUrlDigest(request.fileUrl()), bindingIdentity), lease -> {
                var key = lease.material();
                if (key == null || key.vendor() != target.vendor()
                        || bindingIdentity != null && !bindingIdentity.equals(lease.bindingIdentity())) throw denied();
                Instant deadline = earlier(ownerDeadline, lease.deadline());
                if (key.expiresAt() != null) deadline = earlier(deadline, key.expiresAt());
                var dispatch = new Dispatch(target, clock, lease, key, deadline);
                dispatch.remaining();
                OcrProviderResult result;
                try {
                    result = action.apply(dispatch);
                    requireNoEcho(key, request.fileUrl(), result);
                } catch (ProviderException failure) {
                    if (dispatch.denied.get()) throw denied();
                    if (dispatch.started.get() && failure.outcomeKnown()) {
                        lease.returned(new OcrNativeCredentials.Outcome(failure.errorCode(), failure.retryable()));
                    }
                    throw failure;
                }
                if (!dispatch.started.get() || dispatch.denied.get()) throw denied();
                return lease.persistReturned(result);
            });
        } catch (OcrNativeCredentials.Denied rejected) {
            throw denied();
        }
    }

    public static final class Dispatch {
        private final Target target;
        private final Clock clock;
        private final OcrNativeCredentials.Lease lease;
        private final CloudAccessKey key;
        private final Instant deadline;
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean denied = new AtomicBoolean();

        private Dispatch(Target target, Clock clock, OcrNativeCredentials.Lease lease, CloudAccessKey key, Instant deadline) {
            this.target = target;
            this.clock = clock;
            this.lease = lease;
            this.key = key;
            this.deadline = deadline;
        }

        public CloudAccessKey key() { return key; }

        public Duration remaining() {
            Duration remaining = Duration.between(clock.instant(), earlier(deadline, lease.deadline()));
            if (remaining.toMillis() < 1) throw denied();
            return remaining;
        }

        public OkHttpClient transport(OkHttpClient base) {
            return transport(base, endpoint -> "/".equals(endpoint.getRawPath()));
        }

        public OkHttpClient transport(OkHttpClient base, URI exactEndpoint) {
            Objects.requireNonNull(exactEndpoint);
            return transport(base, exactEndpoint::equals);
        }

        private OkHttpClient transport(OkHttpClient base, Predicate<URI> matchesEndpoint) {
            Duration timeout = remaining();
            return base.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .proxy(Proxy.NO_PROXY).callTimeout(timeout).connectTimeout(timeout).readTimeout(timeout).writeTimeout(timeout)
                    .addNetworkInterceptor(chain -> {
                        try {
                            beforeWire(chain.request().url().uri(), matchesEndpoint, chain.call()::isCanceled);
                        } catch (ProviderException rejected) {
                            throw new IOException(rejected.errorCode());
                        }
                        return chain.proceed(chain.request());
                    }).build();
        }

        private void beforeWire(URI endpoint, Predicate<URI> matchesEndpoint, BooleanSupplier cancelled) {
            try {
                if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted() || !target.origin().toString().equals(HttpsOrigins.canonical(endpoint))
                        || !matchesEndpoint.test(endpoint) || started.get()) throw denied();
                remaining();
                lease.dispatch(endpoint);
                remaining();
                if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted() || !started.compareAndSet(false, true)) throw denied();
            } catch (ProviderException | OcrNativeCredentials.Denied | IllegalArgumentException rejected) {
                denied.set(true);
                throw denied();
            }
        }
    }

    private static void requireNoEcho(CloudAccessKey key, URI sourceUrl, OcrProviderResult result) {
        if (result == null) return;
        String normalized = JSON.writeValueAsString(result);
        String evidence = result.nativeEvidence() == null ? "" : result.nativeEvidence().payload();
        if (containsSecret(normalized, evidence, key.accessKeyId()) || containsSecret(normalized, evidence, key.secretAccessKey())
                || containsSecret(normalized, evidence, key.sessionToken())) {
            throw new ProviderException("OCR_NATIVE_CREDENTIAL_ECHO", "OCR provider response was rejected", false, true);
        }
        // OCR URL storage treats a query-bearing source as an access credential.
        if (sourceUrl != null && sourceUrl.getRawQuery() != null
                && (containsSecret(normalized, evidence, sourceUrl.toString())
                        || containsSecret(normalized, evidence, sourceUrl.toASCIIString()))) {
            throw new ProviderException("OCR_NATIVE_SOURCE_URL_ECHO", "OCR provider response was rejected", false, true);
        }
    }

    private static boolean containsSecret(String normalized, String evidence, String value) {
        if (value == null) return false;
        String encoded = JSON.writeValueAsString(value);
        String needle = encoded.substring(1, encoded.length() - 1);
        return normalized.contains(needle) || evidence.contains(needle);
    }

    private static Instant earlier(Instant first, Instant second) { return first.isBefore(second) ? first : second; }

    private static ProviderException denied() {
        return new ProviderException("OCR_NATIVE_CREDENTIAL_DENIED", "OCR native credential use was denied", false, true);
    }
}
