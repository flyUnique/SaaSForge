package io.saasforge.ocr.adapter.provider.huawei;

import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.OcrHttpTransport;
import io.saasforge.ocr.adapter.provider.OcrNativeSdkCall;
import io.saasforge.ocr.adapter.provider.OcrNativeSignedHttpTransport;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeProviderBinding;
import io.saasforge.ocr.port.OcrProvider;
import okhttp3.OkHttpClient;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class HuaweiOcrProvider implements OcrProvider {
    public enum TextOperation { GENERAL_TEXT, BANK_RECEIPT }
    private final HttpClient client;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String projectId;
    private final TextOperation textOperation;
    private final boolean singleOrientationMode;
    private final boolean eraseSeal;
    private final Duration timeout;
    private final HuaweiOcrRequestSigner signer;
    private final OcrNativeProviderBinding nativeBinding;
    private final OcrNativeSdkCall managed;
    private final OcrLegacyDispatchGate legacyDispatch;
    private final OkHttpClient managedTransport;
    private final Clock clock;

    public HuaweiOcrProvider(HttpClient client, ObjectMapper mapper, URI endpoint, String projectId, String accessKey,
            String secretKey, String sessionToken, TextOperation textOperation, boolean singleOrientationMode,
            boolean eraseSeal, Duration timeout, Clock clock) {
        this(client, mapper, endpoint, projectId, accessKey, secretKey, sessionToken, textOperation,
                singleOrientationMode, eraseSeal, timeout, clock, OcrLegacyDispatchGate.unrestricted());
    }

    public HuaweiOcrProvider(HttpClient client, ObjectMapper mapper, URI endpoint, String projectId, String accessKey,
            String secretKey, String sessionToken, TextOperation textOperation, boolean singleOrientationMode,
            boolean eraseSeal, Duration timeout, Clock clock, OcrLegacyDispatchGate legacyDispatch) {
        this.legacyDispatch = java.util.Objects.requireNonNull(legacyDispatch);
        this.client = client; this.mapper = JsonContractSupport.strictCopy(mapper); this.endpoint = endpoint; this.projectId = projectId;
        this.textOperation = textOperation; this.singleOrientationMode = singleOrientationMode;
        this.eraseSeal = eraseSeal; this.timeout = timeout;
        this.clock = clock;
        this.managed = null;
        this.managedTransport = null;
        signer = new HuaweiOcrRequestSigner(accessKey, secretKey, sessionToken, clock);
        nativeBinding=new io.saasforge.ocr.port.OcrNativeProviderBinding(io.saasforge.ocr.port.OcrNativeProviderBinding.VERSION,providerCode(),
                HuaweiOcrBindingDigests.legacy(endpoint, projectId, accessKey, secretKey, sessionToken,
                        textOperation, singleOrientationMode, eraseSeal, timeout),
                java.util.Map.of("provider",HuaweiOcrProvider.class,"http-transport",OcrHttpTransport.class,
                        "request-signing",HuaweiOcrRequestSigner.class,"response-mapping",HuaweiOcrResponseMapper.class));
    }

    public HuaweiOcrProvider(OkHttpClient transport, ObjectMapper mapper, OcrNativeCredentials.Target target,
            TextOperation textOperation, boolean singleOrientationMode, boolean eraseSeal, Duration timeout, Clock clock,
            OcrNativeCredentials credentials, OcrNativeCredentials.BindingIdentity bindingIdentity) {
        if (target.vendor() != CloudVendor.HUAWEI) throw new IllegalArgumentException("OCR_NATIVE_TARGET_INVALID");
        this.legacyDispatch = null;
        this.client = null;
        this.signer = null;
        this.mapper = JsonContractSupport.strictCopy(mapper);
        this.endpoint = target.origin();
        this.projectId = target.projectId();
        this.textOperation = textOperation;
        this.singleOrientationMode = singleOrientationMode;
        this.eraseSeal = eraseSeal;
        this.timeout = timeout;
        this.clock = clock;
        this.managed = new OcrNativeSdkCall(target, timeout, clock, credentials, bindingIdentity);
        this.managedTransport = transport;
        String digest = HuaweiOcrBindingDigests.managed(target, bindingIdentity, textOperation, singleOrientationMode, eraseSeal, timeout);
        this.nativeBinding = new OcrNativeProviderBinding(OcrNativeProviderBinding.VERSION, providerCode(), digest,
                Map.of("provider", HuaweiOcrProvider.class, "http-transport", OcrNativeSignedHttpTransport.class,
                        "lease", OcrNativeSdkCall.class, "request-signing", HuaweiOcrRequestSigner.class,
                        "response-mapping", HuaweiOcrResponseMapper.class));
    }

    @Override public String providerCode() { return "huawei"; }

    @Override public Optional<OcrNativeProviderBinding> nativeBinding() { return Optional.of(nativeBinding); }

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

    @Override public OcrProviderResult recognize(OcrProviderRequest request) {
        var profile = request.executionProfile();
        if (profile != null && !providerCode().equals(profile.providerCode())) {
            throw new ProviderException("HUAWEI_PROFILE_INVALID", "OCR execution profile does not match provider", false);
        }
        TextOperation effectiveTextOperation = profile == null ? textOperation : TextOperation.valueOf(profile.options().get("operation"));
        boolean effectiveOrientation = profile == null ? singleOrientationMode : Boolean.parseBoolean(profile.options().get("singleOrientationMode"));
        boolean effectiveEraseSeal = profile == null ? eraseSeal : Boolean.parseBoolean(profile.options().get("eraseSeal"));
        String operation = switch (request.recognitionType()) {
            case GENERAL_TEXT -> effectiveTextOperation == TextOperation.BANK_RECEIPT ? "bank-receipt" : "general-text";
            case ADDRESS_PROOF -> "general-text";
            case TABLE -> "general-table";
            default -> throw new ProviderException("HUAWEI_UNSUPPORTED_TYPE", "Huawei OCR does not support this recognition type", false);
        };
        try {
            var values = new LinkedHashMap<String, Object>();
            values.put("url", request.fileUrl().toASCIIString());
            if (operation.equals("general-table")) {
                values.put("return_text_location", true); values.put("return_confidence", true);
            } else if (operation.equals("bank-receipt")) {
                values.put("single_orientation_mode", effectiveOrientation); values.put("erase_seal", effectiveEraseSeal);
            } else {
                values.put("detect_direction", true);
            }
            byte[] body = mapper.writeValueAsBytes(values);
            URI target = endpoint.resolve("/v2/" + projectId + "/ocr/" + operation);
            if (managed != null) {
                return managed.execute(request, dispatch -> {
                    var key = dispatch.key();
                    var scopedSigner = new HuaweiOcrRequestSigner(key.accessKeyId(), key.secretAccessKey(),
                            key.sessionToken(), clock);
                    var reply = OcrNativeSignedHttpTransport.post(dispatch, managedTransport, target, body,
                            scopedSigner.headers(target, projectId, body), "HUAWEI");
                    int status = reply.statusCode();
                    if (status != 200) {
                        throw new ProviderException("HUAWEI_HTTP_" + status, "OCR provider request failed",
                                status == 429 || status >= 500, true);
                    }
                    return response(reply.body(), request, operation, reply.requestId());
                });
            }
            try (var lease = legacyDispatch.acquire(CloudVendor.HUAWEI)) {
                var response = OcrHttpTransport.post(client, target, body, signer.headers(target, projectId, body), timeout, "HUAWEI");
                return response(response.body(), request, operation, response.headers().firstValue("X-Request-Id").orElse(null));
            }
        } catch (ProviderException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new ProviderException("HUAWEI_INVALID_RESPONSE", "Huawei OCR response is invalid", false);
        }
    }

    private OcrProviderResult response(byte[] body, OcrProviderRequest request, String operation, String providerRequestId) {
        var nativeJson = mapper.readTree(body);
        return HuaweiOcrResponseMapper.map(nativeJson, request, operation, providerRequestId).withNativeEvidence(
                io.saasforge.ocr.domain.OcrNativeEvidence.capture(providerCode(), "1", operation, nativeJson,
                        request.fileUrl().toASCIIString()));
    }
}
