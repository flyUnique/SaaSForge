package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReleasePromotionRepository {

    Long saveBundle(ReleaseAccess access, ReleaseBundle bundle, Long originId);

    List<BundleHistoryRecord> findBundleHistory(Long appId, int limit, Long beforeId);

    Optional<TargetRecord> findTarget(Long appId, Long targetId);

    List<TargetRecord> findTargets(Long appId);

    long countTargets(Long appId);

    List<TargetRecord> findTargetPage(Long appId, long offset, int limit);

    /** Resolves App-scoped provenance within the receive transaction, preserving the trusted first writer; the catalog does not grant receive permission. */
    Long resolveOrigin(ReleaseAccess access, String originDomain);

    PromotionRecord preparePromotion(
            ReleaseAccess access,
            Long targetId,
            Long bundleId,
            String idempotencyKey,
            String targetEnvironmentId
    );

    void recordPromotionReceipt(
            ReleaseAccess access,
            Long promotionId,
            Receipt receipt
    );

    void completePromotion(ReleaseAccess access, Long promotionId, Receipt receipt);

    void recordPromotionConflict(ReleaseAccess access, Long promotionId);

    Receipt receive(
            ReleaseAccess access,
            Long originId,
            ReleaseBundle bundle,
            String requestKey,
            String targetEnvironmentId
    );

    Optional<Receipt> findReceipt(
            Long appId,
            Long operationTenantId,
            Long requesterId,
            String requestKey,
            String targetEnvironmentId,
            String targetAppCode
    );

    record TargetRecord(
            Long id,
            Long appId,
            String targetCode,
            String targetEnvironmentId,
            String targetAppCode,
            URI serviceBaseUri,
            String status,
            long versionNo
    ) {
    }

    record BundleHistoryRecord(
            Long id,
            List<ArtifactRef> roots,
            String bundleDigest,
            int artifactCount,
            Instant createdAt,
            long pushCount,
            long receivedCount
    ) {
    }

    record PromotionRecord(
            Long id,
            Long appId,
            Long targetId,
            Long bundleId,
            String idempotencyKey,
            String targetEnvironmentId,
            Long targetInstallationId,
            String state,
            long versionNo,
            String deliveryOutcome,
            String confirmedReceiptState,
            String confirmedBundleDigest
    ) {
        public PromotionRecord(Long id, Long appId, Long targetId, Long bundleId, String idempotencyKey,
                String targetEnvironmentId, Long targetInstallationId, String state, long versionNo) {
            this(id, appId, targetId, bundleId, idempotencyKey, targetEnvironmentId, targetInstallationId, state,
                    versionNo, null, null, null);
        }

        public Optional<Receipt> completedReceipt(String appCode, String bundleDigest) {
            if (!"COMPLETE".equals(deliveryOutcome)) return Optional.empty();
            if (!bundleDigest.equals(confirmedBundleDigest)) {
                throw new IllegalStateException("METADATA_RELEASE_PROMOTION_RECEIPT_CONFLICT");
            }
            return Optional.of(new Receipt(targetEnvironmentId, targetInstallationId,
                    InstallationState.valueOf(confirmedReceiptState),
                    new io.saasforge.metadatarelease.port.ReleaseTransportPort.ReceiptProof(
                            appCode, idempotencyKey, confirmedBundleDigest)));
        }
    }
}
