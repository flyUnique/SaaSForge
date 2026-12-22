package io.saasforge.ocr.application;

import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.List;
import java.util.Objects;

public final class SynchronousOcrRecognitionService {

    private static final Logger log = LoggerFactory.getLogger(SynchronousOcrRecognitionService.class);
    private static final int MAX_RESULT_COLLECTION_SIZE = 10_000;

    private final OcrProviderRegistry providers;
    private final OcrExecutionProfileRegistry profiles;

    public SynchronousOcrRecognitionService(OcrProvider provider) {
        this(new OcrProviderRegistry(List.of(Objects.requireNonNull(provider, "provider must not be null")), null));
    }

    public SynchronousOcrRecognitionService(OcrProviderRegistry providers) {
        this(providers, OcrExecutionProfileRegistry.empty());
    }

    public SynchronousOcrRecognitionService(OcrProviderRegistry providers, OcrExecutionProfileRegistry profiles) {
        this.providers = Objects.requireNonNull(providers, "providers must not be null");
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
    }

    public OcrProviderResult recognize(SynchronousOcrCommand command) {
        return recognize(command, false);
    }

    public OcrProviderResult recognizeUrl(SynchronousOcrCommand command) {
        return recognize(command, true);
    }

    public OcrProviderResult recognize(SynchronousOcrCommand command, io.saasforge.ocr.port.OcrResourceDispatch resources) {
        Objects.requireNonNull(resources);
        return recognizeOwned(command, (provider, profile, call) ->
                resources.execute(provider, profile, () -> call.apply(command.attempt())));
    }

    public OcrProviderResult recognizeOwned(SynchronousOcrCommand command, io.saasforge.ocr.port.OcrResourceDispatch.Owned resources) {
        return recognize(command, false, Objects.requireNonNull(resources), false);
    }

    public OcrProviderResult recognizeWithManagedResource(SynchronousOcrCommand command,
            io.saasforge.ocr.port.OcrResourceDispatch.Owned resources) {
        return recognize(command, false, Objects.requireNonNull(resources), true);
    }

    public java.util.Optional<OcrProviderResult> recoverNative(SynchronousOcrCommand command,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner) {
        if (owner == null) return java.util.Optional.empty();
        validate(command, false);
        var profile = command.executionProfile();
        if (profile != null) {
            profiles.requireFrozen(owner.sourceAppId(), profile);
            if (command.providerCode() != null && !OcrProviderRegistry.canonicalCode(command.providerCode()).equals(profile.providerCode()))
                throw new OcrCapabilityException("OCR_EXECUTION_PROFILE_CONFLICT", "OCR provider conflicts with its profile", false);
        }
        var provider = providers.select(profile == null ? command.providerCode() : profile.providerCode());
        try {
            var recovered = provider.recoverNative(owner, command.recognitionType(), profile);
            recovered.ifPresent(this::validateResult);
            return recovered;
        } catch (ProviderException rejected) {
            throw providerException(rejected);
        }
    }

    public String selectedNativeProviderCode(String providerCode) {
        return providers.findSelected(providerCode)
                .filter(provider -> provider.requiresManagedCredentialProof() && !provider.requiresHttpCredentialProof())
                .map(OcrProvider::providerCode).map(OcrProviderRegistry::canonicalCode).orElse(null);
    }

    public boolean usesNativeWriteback(String providerCode, io.saasforge.ocr.domain.OcrExecutionProfile profile) {
        return selectedNativeProviderCode(profile == null ? providerCode : profile.providerCode()) != null;
    }

    public void settleNativeArtifact(SynchronousOcrCommand command,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner, Long artifactId) {
        settleNativeArtifact(command.providerCode(),command.recognitionType(),command.executionProfile(),owner,artifactId);
    }

    public void settleNativeArtifact(String providerCode, io.saasforge.ocr.domain.OcrRecognitionType type,
            io.saasforge.ocr.domain.OcrExecutionProfile profile,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner, Long artifactId) {
        if (owner == null) return;
        var provider = providers.select(profile == null ? providerCode : profile.providerCode());
        try { provider.settleNativeArtifact(owner, type, profile, artifactId); }
        catch (ProviderException rejected) { throw providerException(rejected); }
    }

    private OcrProviderResult recognize(SynchronousOcrCommand command, boolean directUrl) {
        return recognize(command, directUrl, (provider, profile, call) -> call.apply(command.attempt()), false);
    }

    private OcrProviderResult recognize(SynchronousOcrCommand command, boolean directUrl,
            io.saasforge.ocr.port.OcrResourceDispatch.Owned resources, boolean managedOnly) {
        validate(command, directUrl);
        var profile = command.executionProfile();
        if (profile != null) {
            profiles.requireFrozen(profile.sourceAppId(), profile);
            if (command.providerCode() != null && !OcrProviderRegistry.canonicalCode(command.providerCode()).equals(profile.providerCode())) {
                throw new OcrCapabilityException("OCR_EXECUTION_PROFILE_CONFLICT", "OCR provider conflicts with its profile", false);
            }
        }
        OcrProvider provider = providers.select(profile == null ? command.providerCode() : profile.providerCode());
        if (managedOnly && !provider.requiresManagedCredentialProof()) return invokeProvider(command, provider);
        return resources.execute(OcrProviderRegistry.canonicalCode(provider.providerCode()), profile,
                attempt -> invokeProvider(command.withAttempt(attempt), provider));
    }

    private OcrProviderResult invokeProvider(SynchronousOcrCommand command, OcrProvider provider) {
        long startedAt = System.nanoTime();
        String providerCode = "UNRESOLVED";
        try {
            var profile = command.executionProfile();
            providerCode = OcrProviderRegistry.canonicalCode(provider.providerCode());
            OcrProviderResult result = provider.recognize(new OcrProvider.OcrProviderRequest(
                    command.recognitionType(),
                    command.fileUrl(),
                    command.filename(),
                    command.contentType(),
                    command.imageWidth(),
                    command.imageHeight(),
                    profile,
                    command.attempt()
            ));
            validateResult(result);
            log("OCR_RECOGNITION_COMPLETED", providerCode, command, startedAt);
            return result;
        } catch (ProviderException exception) {
            OcrCapabilityException capabilityException = providerException(exception);
            log(capabilityException.errorCode(), providerCode, command, startedAt, exception.httpStatus());
            throw capabilityException;
        } catch (OcrCapabilityException exception) {
            log(exception.errorCode(), providerCode, command, startedAt);
            throw exception;
        } catch (RuntimeException exception) {
            OcrCapabilityException capabilityException = new OcrCapabilityException(
                    "OCR_PROVIDER_UNAVAILABLE",
                    "OCR provider is unavailable",
                    true
            );
            log(capabilityException.errorCode(), providerCode, command, startedAt);
            throw capabilityException;
        }
    }

    private void validate(SynchronousOcrCommand command, boolean directUrl) {
        if (command == null || command.recognitionType() == null) {
            throw invalidRequest();
        }
        try {
            new OcrUrlInput(command.fileUrl(), command.filename(), command.contentType(), command.imageWidth(), command.imageHeight());
        } catch (IllegalArgumentException failure) {
            throw invalidRequest();
        }
        URI fileUrl = command.fileUrl();
        if (!directUrl && !"https".equalsIgnoreCase(fileUrl.getScheme()) && !isLoopback(fileUrl)) {
            throw invalidRequest();
        }
    }

    private void validateResult(OcrProviderResult result) {
        if (result == null || result.fields().size() > MAX_RESULT_COLLECTION_SIZE
                || result.textBlocks().size() > MAX_RESULT_COLLECTION_SIZE
                || result.tables().size() > MAX_RESULT_COLLECTION_SIZE
                || result.warnings().size() > MAX_RESULT_COLLECTION_SIZE) {
            throw new OcrCapabilityException(
                    "OCR_PROVIDER_RESPONSE_INVALID",
                    "OCR provider returned an invalid response",
                    false, true
            );
        }
    }

    private OcrCapabilityException providerException(ProviderException exception) {
        if (exception.retryable()) {
            return new OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "OCR provider is unavailable", true, exception.outcomeKnown());
        }
        return new OcrCapabilityException("OCR_PROVIDER_REJECTED", "OCR provider rejected the request", false, exception.outcomeKnown());
    }

    private OcrCapabilityException invalidRequest() {
        return new OcrCapabilityException("OCR_SYNC_REQUEST_INVALID", "OCR synchronous request is invalid", false);
    }

    private boolean isLoopback(URI fileUrl) {
        String host = fileUrl.getHost();
        return "http".equalsIgnoreCase(fileUrl.getScheme())
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host) || "[::1]".equals(host));
    }

    private void log(String errorCode, String providerCode, SynchronousOcrCommand command, long startedAt) {
        log(errorCode, providerCode, command, startedAt, null);
    }

    private void log(String errorCode, String providerCode, SynchronousOcrCommand command, long startedAt, Integer providerHttpStatus) {
        String recognitionType = command == null || command.recognitionType() == null ? "UNKNOWN" : command.recognitionType().name();
        log.info(
                "synchronousOcrRecognition providerCode={} recognitionType={} errorCode={} providerHttpStatus={} durationMs={}",
                providerCode,
                recognitionType,
                errorCode,
                providerHttpStatus == null ? "UNKNOWN" : providerHttpStatus,
                (System.nanoTime() - startedAt) / 1_000_000
        );
    }
}
