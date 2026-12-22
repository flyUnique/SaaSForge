package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public interface ReleaseTransportPort {

    TargetIdentity identify(Execution execution);

    Receipt push(Execution execution, ReleaseBundle bundle, String idempotencyKey);

    Receipt lookup(Execution execution, String idempotencyKey);

    AttachmentReceipt pushAttachment(Execution execution, Long installationId, ArtifactRef source,
            PortableAttachment descriptor, InputStream content, int maxBytes);

    /** Owning application supplies the exact persisted target and authorized operation proof. */
    interface Execution {
        ReleaseAccess access();
        TargetRecord target();
    }

    enum Operation {
        IDENTITY, PUSH, LOOKUP, ATTACHMENT
    }

    record Request(Operation operation, URI endpoint, String method, String idempotencyKey,
            Long installationId, String artifactDigest, String attachmentKey) {

        private static final String RECEIVER = "/api/v1/metadata-releases/receiver/";

        public static Request identity(TargetRecord target) {
            return new Request(Operation.IDENTITY, target.serviceBaseUri().resolve(RECEIVER + "identity"),
                    "GET", null, null, null, null);
        }

        public static Request push(TargetRecord target, String key) {
            return new Request(Operation.PUSH, target.serviceBaseUri().resolve(RECEIVER + "v2/bundles"),
                    "POST", requireKey(key), null, null, null);
        }

        public static Request lookup(TargetRecord target, String key) {
            String encoded = URLEncoder.encode(requireKey(key), StandardCharsets.UTF_8);
            return new Request(Operation.LOOKUP, target.serviceBaseUri().resolve(RECEIVER + "v2/receipts/" + encoded),
                    "GET", key, null, null, null);
        }

        public static Request attachment(TargetRecord target, Long installationId, String digest, String logicalKey) {
            if (installationId == null || installationId <= 0 || digest == null || !digest.matches("[0-9a-f]{64}")
                    || logicalKey == null || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
                throw new IllegalArgumentException("METADATA_RELEASE_ATTACHMENT_REQUEST_INVALID");
            }
            return new Request(Operation.ATTACHMENT, target.serviceBaseUri().resolve(
                    RECEIVER + "v2/installations/" + installationId + "/attachments/" + digest + "/" + logicalKey),
                    "POST", null, installationId, digest, logicalKey);
        }

        public boolean matches(TargetRecord target) {
            return equals(switch (operation) {
                case IDENTITY -> identity(target);
                case PUSH -> push(target, idempotencyKey);
                case LOOKUP -> lookup(target, idempotencyKey);
                case ATTACHMENT -> attachment(target, installationId, artifactDigest, attachmentKey);
            });
        }

        private static String requireKey(String key) {
            if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) {
                throw new IllegalArgumentException("METADATA_RELEASE_IDEMPOTENCY_KEY_INVALID");
            }
            return key;
        }
    }

    /** An admitted POST already owns this promotion. Only the original receipt may now be queried. */
    final class ReceiptLookupRequired extends RuntimeException {
        public ReceiptLookupRequired() { super("METADATA_RELEASE_RECEIPT_LOOKUP_REQUIRED"); }
    }

    record AttachmentReceipt(String artifactDigest, String logicalKey, String checksumSha256, Long fileId, String fileCode, String state) {
        public AttachmentReceipt {
            if (artifactDigest == null || !artifactDigest.matches("[0-9a-f]{64}") || checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}")
                    || logicalKey == null || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                    || fileId == null || fileId <= 0 || fileCode == null || fileCode.isBlank() || fileCode.length() > 256
                    || fileCode.chars().anyMatch(Character::isISOControl) || !fileCode.equals(fileCode.trim()) || !"AVAILABLE".equals(state))
                throw new IllegalArgumentException("METADATA_RELEASE_ATTACHMENT_RECEIPT_INVALID");
        }
    }

    record TargetIdentity(String targetEnvironmentId, String targetAppCode) {
        public TargetIdentity {
            requireText(targetEnvironmentId, "targetEnvironmentId");
            requireText(targetAppCode, "targetAppCode");
        }

        private static void requireText(String value, String field) {
            if (value == null || value.isBlank() || !value.equals(value.trim())) {
                throw new IllegalArgumentException(field + " must be non-blank and trimmed");
            }
        }
    }

    record Receipt(
            String targetEnvironmentId,
            Long installationId,
            InstallationState state,
            ReceiptProof proof
    ) {
        public Receipt(String targetEnvironmentId, Long installationId, InstallationState state) {
            this(targetEnvironmentId, installationId, state, null);
        }

        public Receipt {
            if (targetEnvironmentId == null || targetEnvironmentId.isBlank()
                    || !targetEnvironmentId.equals(targetEnvironmentId.trim())) {
                throw new IllegalArgumentException("targetEnvironmentId must be non-blank and trimmed");
            }
            if (installationId == null || installationId <= 0) {
                throw new IllegalArgumentException("installationId must be positive");
            }
            Objects.requireNonNull(state, "state must not be null");
        }
    }
    /** The authenticated receiver derives this proof from the durable installation under the requester scope. */
    record ReceiptProof(String targetAppCode, String requestKey, String bundleDigest) {
        public ReceiptProof {
            if (targetAppCode == null || targetAppCode.isBlank() || !targetAppCode.equals(targetAppCode.trim())
                    || requestKey == null || !requestKey.matches("[A-Za-z0-9._:-]{1,128}")
                    || bundleDigest == null || !bundleDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("METADATA_RELEASE_TARGET_RECEIPT_PROOF_INVALID");
            }
        }
    }
}
