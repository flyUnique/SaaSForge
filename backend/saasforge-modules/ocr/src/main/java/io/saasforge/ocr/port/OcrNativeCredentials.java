package io.saasforge.ocr.port;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrProviderResult;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** App-owned material authorization for one physical native OCR SDK effect. */
public interface OcrNativeCredentials {
    record Selection(Long id, long revision) {
        public Selection {
            if (id == null || id <= 0 || revision <= 0) throw new IllegalArgumentException("OCR_NATIVE_REGISTRATION_INVALID");
        }
    }

    record Target(CloudVendor vendor, URI origin, String region, String projectId, Selection selection, String optionsDigest) {
        public Target(CloudVendor vendor, URI origin, String region) {
            this(vendor, origin, region, null, null, null);
        }

        public Target(CloudVendor vendor, URI origin, String region, String projectId) {
            this(vendor, origin, region, projectId, null, null);
        }

        public Target(CloudVendor vendor, URI origin, String region, Selection selection) {
            this(vendor, origin, region, null, selection, null);
        }

        public Target {
            Objects.requireNonNull(vendor);
            origin = URI.create(HttpsOrigins.requireOrigin(origin));
            if (region == null || !region.matches("[a-z][a-z0-9-]{0,62}")
                    || (vendor == CloudVendor.HUAWEI) != (projectId != null)
                    || projectId != null && !projectId.matches("[A-Za-z0-9_-]{1,64}")
                    || optionsDigest != null && (vendor != CloudVendor.HUAWEI || !optionsDigest.matches("[a-f0-9]{64}"))) {
                throw new IllegalArgumentException("OCR_NATIVE_TARGET_INVALID");
            }
        }

        public String authority() {
            return origin.getPort() == 443 ? origin.getHost() : origin.getRawAuthority();
        }
    }

    static String huaweiOptionsDigest(String operation, boolean singleOrientation, boolean eraseSeal) {
        return Sha256Digests.framed("huawei-ocr-options-v1", operation,
                Boolean.toString(singleOrientation), Boolean.toString(eraseSeal));
    }

    record BindingIdentity(long registrationId, long revision, long bindingId, long bindingGeneration) {
        public BindingIdentity {
            if (registrationId <= 0 || revision <= 0 || bindingId <= 0 || bindingGeneration <= 0) {
                throw new IllegalArgumentException("OCR_NATIVE_BINDING_IDENTITY_INVALID");
            }
        }
    }

    record Request(Target target, ProviderHttpCredentials.Attempt owner, OcrExecutionProfile profile,
            OcrRecognitionType recognitionType, Duration timeout, String sourceUrlDigest, BindingIdentity bindingIdentity) {
        public Request(Target target, ProviderHttpCredentials.Attempt owner, OcrExecutionProfile profile,
                OcrRecognitionType recognitionType, Duration timeout, String sourceUrlDigest) {
            this(target, owner, profile, recognitionType, timeout, sourceUrlDigest, null);
        }

        public Request {
            Objects.requireNonNull(target);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(recognitionType);
            if (sourceUrlDigest == null || !sourceUrlDigest.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("OCR_NATIVE_SOURCE_INVALID");
            if (timeout == null || timeout.isNegative() || timeout.isZero()) throw new IllegalArgumentException("OCR_NATIVE_TIMEOUT_INVALID");
        }
    }

    static String sourceUrlDigest(URI url) {
        return Sha256Digests.framed("ocr-native-source-url", url.toString());
    }

    record AcceptedJob(Long tenantId, Long sourceAppId, Long recognitionId, Long jobId, OcrRecognitionType recognitionType) { }

    record Recovery(Target target, ProviderHttpCredentials.Attempt owner, OcrExecutionProfile profile,
            OcrRecognitionType recognitionType) { }

    default void pinAcceptedJob(Target target, AcceptedJob job) { }

    default Optional<OcrProviderResult> recover(Recovery request) { return Optional.empty(); }

    default void publishAcceptedJob(Recovery request, Runnable publish) { publish.run(); }

    default void settleArtifact(Recovery request, Long artifactId) { }

    interface Lease {
        CloudAccessKey material();
        Instant deadline();
        default BindingIdentity bindingIdentity() { return null; }
        /** Revalidates the owner and material and commits the dispatch before request bytes are sent. */
        void dispatch(URI actualEndpoint);
        void returned(Outcome outcome);
        default void returned(OcrProviderResult result) { returned(new Outcome(null, false)); }
        default OcrProviderResult persistReturned(OcrProviderResult result) {
            returned(result);
            return result;
        }
    }

    record Outcome(String safeFailureCode, boolean retryable) {
        public Outcome {
            if (safeFailureCode == null ? retryable : !safeFailureCode.matches("[A-Z0-9_]{1,64}"))
                throw new IllegalArgumentException("OCR_NATIVE_OUTCOME_INVALID");
        }
    }

    /** Verifies an explicit managed selection before building the provider client. */
    default void requireTarget(Target target) { }

    default void requireLegacyTargetAllowed(CloudVendor vendor) { }

    /** Non-secret coordinates for the verified configuration used by a published native manifest. */
    default BindingIdentity bindingIdentity(Target target) { throw new Denied(); }

    <T> T use(Request request, Function<Lease, T> action);

    final class Denied extends RuntimeException {
        public Denied() { super("OCR_NATIVE_CREDENTIAL_DENIED"); }
    }
}
