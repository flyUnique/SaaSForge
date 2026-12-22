package io.saasforge.ocr.adapter.provider.volcengine;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.OcrNativeSdkCall;
import io.saasforge.ocr.adapter.provider.OcrNativeSignedHttpTransport;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrProvider;
import okhttp3.OkHttpClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

/** Native intelligent-visual OpenAPI adapter. Retries remain owned by the OCR application/job lifecycle. */
public final class VolcengineOcrProvider implements OcrProvider {
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private final HttpClient client;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final Duration timeout;
    private final VolcengineOcrRequestSigner signer;
    private final OcrNativeSdkCall managed;
    private final OcrLegacyDispatchGate legacyDispatch;
    private final OkHttpClient managedTransport;
    private final String region;
    private final Clock clock;

    public VolcengineOcrProvider(HttpClient client, ObjectMapper mapper, URI endpoint, String region,
            String accessKeyId, String secretAccessKey, String sessionToken, Duration timeout, Clock clock) {
        this(client, mapper, endpoint, region, accessKeyId, secretAccessKey, sessionToken, timeout, clock,
                OcrLegacyDispatchGate.unrestricted());
    }

    public VolcengineOcrProvider(HttpClient client, ObjectMapper mapper, URI endpoint, String region,
            String accessKeyId, String secretAccessKey, String sessionToken, Duration timeout, Clock clock,
            OcrLegacyDispatchGate legacyDispatch) {
        this.legacyDispatch = java.util.Objects.requireNonNull(legacyDispatch);
        this.client = client;
        this.mapper = mapper;
        this.endpoint = endpoint;
        this.timeout = timeout;
        this.region = region;
        this.clock = clock;
        this.managed = null;
        this.managedTransport = null;
        this.signer = new VolcengineOcrRequestSigner(region, accessKeyId, secretAccessKey, sessionToken, clock);
    }

    public VolcengineOcrProvider(OkHttpClient transport, ObjectMapper mapper, OcrNativeCredentials.Target target,
            Duration timeout, Clock clock, OcrNativeCredentials credentials) {
        if (target.vendor() != CloudVendor.VOLCENGINE) throw new IllegalArgumentException("OCR_NATIVE_TARGET_INVALID");
        this.legacyDispatch = null;
        this.client = null;
        this.signer = null;
        this.mapper = mapper;
        this.endpoint = target.origin();
        this.region = target.region();
        this.timeout = timeout;
        this.clock = clock;
        this.managed = new OcrNativeSdkCall(target, timeout, clock, credentials);
        this.managedTransport = transport;
    }

    @Override public String providerCode() { return "volcengine"; }

    @Override public boolean requiresManagedCredentialProof() { return managed != null; }

    @Override public void pinAcceptedNativeJob(io.saasforge.ocr.port.OcrNativeCredentials.AcceptedJob job) {
        if (managed != null) managed.pinAcceptedJob(job);
    }

    @Override public java.util.Optional<OcrProviderResult> recoverNative(
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile) {
        return managed == null ? java.util.Optional.empty() : managed.recover(owner, type, profile);
    }

    @Override public void publishAcceptedNativeJob(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Runnable publish) {
        if (managed == null) publish.run();
        else managed.publishAcceptedJob(owner, type, profile, publish);
    }

    @Override public void settleNativeArtifact(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Long artifactId) {
        if (managed != null) managed.settleArtifact(owner, type, profile, artifactId);
    }

    @Override
    public OcrProviderResult recognize(OcrProviderRequest request) {
        String action = switch (request.recognitionType()) {
            case GENERAL_TEXT, ADDRESS_PROOF -> "OCRNormal";
            case ID_CARD -> "IDCard";
            default -> throw new ProviderException("VOLCENGINE_UNSUPPORTED_TYPE", "Volcengine OCR does not support this recognition type", false);
        };
        try {
            String query = "Action=" + action + "&Version=2020-08-26";
            byte[] body = ("image_url=" + URLEncoder.encode(request.fileUrl().toASCIIString(), StandardCharsets.UTF_8)
                    + ("IDCard".equals(action) ? "&version=v3" : "")).getBytes(StandardCharsets.UTF_8);
            URI target = endpoint.resolve("/?" + query);
            if (managed != null) {
                return managed.execute(request, dispatch -> {
                    var key = dispatch.key();
                    var scopedSigner = new VolcengineOcrRequestSigner(region, key.accessKeyId(), key.secretAccessKey(),
                            key.sessionToken(), clock);
                    var reply = OcrNativeSignedHttpTransport.post(dispatch, managedTransport, target, body,
                            scopedSigner.headers(endpoint, query, body), "VOLCENGINE");
                    return response(reply.statusCode(), reply.body(), request, action);
                });
            }
            try (var lease = legacyDispatch.acquire(CloudVendor.VOLCENGINE)) {
                var builder = HttpRequest.newBuilder(target).timeout(timeout)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body));
                signer.headers(endpoint, query, body).forEach(builder::header);
                HttpResponse<byte[]> response = client.send(builder.build(), BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
                return response(response.statusCode(), response.body(), request, action);
            }
        } catch (ProviderException failure) {
            throw failure;
        } catch (HttpTimeoutException timeoutFailure) {
            throw new ProviderException("VOLCENGINE_TIMEOUT", "Volcengine OCR timed out", true);
        } catch (IOException networkFailure) {
            if (BoundedHttpResponseBodies.exceedsBudget(networkFailure)) {
                throw new ProviderException("VOLCENGINE_RESPONSE_TOO_LARGE", "Volcengine OCR response exceeded its byte budget", false);
            }
            throw new ProviderException("VOLCENGINE_NETWORK_ERROR", "Volcengine OCR request failed", true);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ProviderException("VOLCENGINE_INTERRUPTED", "Volcengine OCR was interrupted", true);
        } catch (Exception invalidResponse) {
            throw new ProviderException("VOLCENGINE_INVALID_RESPONSE", "Volcengine OCR response is invalid", false);
        }
    }

    private OcrProviderResult response(int status, byte[] body, OcrProviderRequest request, String action) {
        if (status != 200) {
            // The visual API also uses HTTP 502 for its input size limit.
            if (status == 502 && oversizedInput(body)) {
                throw new ProviderException("VOLCENGINE_BUSINESS_ERROR", "Volcengine OCR input exceeds its size limit", false, true);
            }
            throw new ProviderException("VOLCENGINE_HTTP_" + status, "Volcengine OCR request failed",
                    status == 429 || status >= 500, true);
        }
        var nativeJson = mapper.readTree(body);
        return VolcengineOcrResponseMapper.map(nativeJson, request).withNativeEvidence(
                io.saasforge.ocr.domain.OcrNativeEvidence.capture(providerCode(), "1", action, nativeJson,
                        request.fileUrl().toASCIIString()));
    }

    private boolean oversizedInput(byte[] body) {
        try {
            var root = mapper.readTree(body);
            return root != null && root.path("code").isIntegralNumber() && root.path("code").canConvertToInt()
                    && root.path("code").asInt() == 50205;
        } catch (JacksonException invalidBody) {
            return false;
        }
    }
}
