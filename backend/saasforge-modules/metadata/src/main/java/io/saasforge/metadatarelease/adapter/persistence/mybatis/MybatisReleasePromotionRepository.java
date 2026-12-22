package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.ReceiptProof;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReleasePromotionRepository implements ReleasePromotionRepository {

    private final ReleasePromotionMapper mapper;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private static final TypeReference<List<ArtifactRef>> ROOTS_TYPE = new TypeReference<>() {
    };

    public MybatisReleasePromotionRepository(
            ReleasePromotionMapper mapper,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild().build();
    }

    @Override
    public Long saveBundle(ReleaseAccess access, ReleaseBundle bundle, Long originId) {
        requireTransaction();
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(bundle, "bundle");
        ReleasePromotionMapper.BundleIdentityRow byKey = mapper.findBundleByKey(
                access.appId(), bundle.originBundleKey());
        if (byKey != null) {
            if (!byKey.bundleDigest().equals(bundle.bundleDigest())) {
                throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
            }
            return byKey.id();
        }
        ReleasePromotionMapper.BundleIdentityRow byDigest = mapper.findBundleByDigest(
                access.appId(), bundle.bundleDigest());
        if (byDigest != null) {
            return byDigest.id();
        }
        Long bundleId = MybatisPlusIdGenerator.nextId();
        Instant now = clock.instant();
        int inserted = mapper.insertBundle(
                bundleId, access.appId(), originId, bundle.schemaVersion(),
                bundle.originBundleKey(), bundle.bundleDigest(), bundle.roots().size(),
                bundle.artifacts().size(), write(bundle), access.actor().type().name(),
                access.actor().id(), access.actor().executionReference(), now);
        if (inserted == 0) {
            ReleasePromotionMapper.BundleIdentityRow winner = mapper.findBundleByDigest(
                    access.appId(), bundle.bundleDigest());
            if (winner == null || !winner.originBundleKey().equals(bundle.originBundleKey())) {
                throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
            }
            return winner.id();
        }
        Map<ArtifactRef, Long> artifactIds = new LinkedHashMap<>();
        for (PortableArtifact artifact : bundle.artifacts()) {
            Long artifactId = MybatisPlusIdGenerator.nextId();
            artifactIds.put(artifact.ref(), artifactId);
            ArtifactRef ref = artifact.ref();
            if (mapper.insertArtifact(
                    artifactId, access.appId(), bundleId, ref.key().resourceType(),
                    ref.key().metadataScope(), ref.key().appCode(), ref.key().tenantCode(), ref.key().resourceCode(),
                    ref.originDomain(), ref.version(), ref.portableDigest(),
                    artifact.schemaVersion(), artifact.payloadJson(),
                    write(artifact.environmentRequirements()), write(artifact.capabilities()), write(artifact.attachments()), now) != 1) {
                throw new IllegalStateException("METADATA_RELEASE_ARTIFACT_NOT_SAVED");
            }
        }
        for (PortableArtifact artifact : bundle.artifacts()) {
            for (ArtifactRef dependency : artifact.dependencies()) {
                Long dependencyId = artifactIds.get(dependency);
                if (dependencyId == null) {
                    throw new IllegalArgumentException("RELEASE_DEPENDENCY_MISSING");
                }
                ArtifactRef ref = dependency;
                if (mapper.insertDependency(
                        MybatisPlusIdGenerator.nextId(), access.appId(), bundleId,
                        artifactIds.get(artifact.ref()), dependencyId,
                        ref.key().resourceType(), ref.key().metadataScope(), ref.key().appCode(), ref.key().tenantCode(),
                        ref.key().resourceCode(), ref.originDomain(), ref.version(),
                        ref.portableDigest(), now) != 1) {
                    throw new IllegalStateException("METADATA_RELEASE_DEPENDENCY_NOT_SAVED");
                }
            }
        }
        return bundleId;
    }

    @Override
    public List<BundleHistoryRecord> findBundleHistory(Long appId, int limit, Long beforeId) {
        return mapper.findBundleHistory(positive(appId, "appId"), limit, beforeId).stream()
                .map(row -> new BundleHistoryRecord(
                        row.id(), readRoots(row.rootsJson()), row.bundleDigest(),
                        row.artifactCount(), row.createdAt(), row.pushCount(), row.receivedCount()))
                .toList();
    }

    @Override
    public Optional<TargetRecord> findTarget(Long appId, Long targetId) {
        return mapper.findTarget(positive(appId, "appId"), positive(targetId, "targetId"))
                .map(MybatisReleasePromotionRepository::target);
    }

    @Override
    public List<TargetRecord> findTargets(Long appId) {
        return mapper.findTargets(positive(appId, "appId")).stream()
                .map(MybatisReleasePromotionRepository::target)
                .toList();
    }

    @Override
    public long countTargets(Long appId) {
        return mapper.countTargets(positive(appId, "appId"));
    }

    @Override
    public List<TargetRecord> findTargetPage(Long appId, long offset, int limit) {
        return mapper.findTargetPage(positive(appId, "appId"), offset, limit).stream()
                .map(MybatisReleasePromotionRepository::target)
                .toList();
    }

    @Override
    public Long resolveOrigin(ReleaseAccess access, String originDomain) {
        requireTransaction();
        Objects.requireNonNull(access, "access");
        String domain = required(originDomain, "originDomain");
        Long existing = mapper.findOriginId(access.appId(), domain);
        if (existing != null) {
            return existing;
        }
        Long originId = MybatisPlusIdGenerator.nextId();
        mapper.insertOrigin(originId, access.appId(), "received-" + originId, domain, domain,
                access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), clock.instant());
        Long resolved = mapper.findOriginId(access.appId(), domain);
        if (resolved == null) {
            throw new IllegalStateException("METADATA_RELEASE_ORIGIN_NOT_CREATED");
        }
        return resolved;
    }

    @Override
    public PromotionRecord preparePromotion(
            ReleaseAccess access,
            Long targetId,
            Long bundleId,
            String idempotencyKey,
            String targetEnvironmentId
    ) {
        requireTransaction();
        mapper.insertPromotion(
                MybatisPlusIdGenerator.nextId(), access.appId(), positive(targetId, "targetId"),
                positive(bundleId, "bundleId"), required(idempotencyKey, "idempotencyKey"),
                required(targetEnvironmentId, "targetEnvironmentId"),
                access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), clock.instant());
        ReleasePromotionMapper.PromotionRow row = mapper.findPromotion(
                access.appId(), targetId, idempotencyKey);
        if (row == null || !row.bundleId().equals(bundleId)
                || !row.targetEnvironmentId().equals(targetEnvironmentId)) {
            throw new IllegalArgumentException("METADATA_RELEASE_IDEMPOTENCY_CONFLICT");
        }
        return promotion(row);
    }

    @Override
    public void recordPromotionReceipt(
            ReleaseAccess access,
            Long promotionId,
            Receipt receipt
    ) {
        requireTransaction();
        Objects.requireNonNull(receipt, "receipt");
        String state = promotionState(receipt.state());
        if (mapper.updatePromotionReceipt(
                access.appId(), positive(promotionId, "promotionId"), receipt.installationId(),
                state, access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), clock.instant()) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_PROMOTION_RECEIPT_CONFLICT");
        }
    }

    @Override
    public void completePromotion(ReleaseAccess access, Long promotionId, Receipt receipt) {
        requireTransaction();
        if (mapper.completePromotion(access.appId(), promotionId, receipt.installationId(), receipt.state().name(),
                receipt.proof().bundleDigest(), clock.instant()) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_PROMOTION_RECEIPT_CONFLICT");
        }
    }

    @Override
    public void recordPromotionConflict(ReleaseAccess access, Long promotionId) {
        requireTransaction();
        if (mapper.recordPromotionConflict(access.appId(), promotionId, clock.instant()) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_PROMOTION_RECEIPT_CONFLICT");
        }
    }

    @Override
    public Receipt receive(
            ReleaseAccess access,
            Long originId,
            ReleaseBundle bundle,
            String requestKey,
            String targetEnvironmentId
    ) {
        requireTransaction();
        Long bundleId = saveBundle(access, bundle, positive(originId, "originId"));
        String key = required(requestKey, "requestKey");
        ReleasePromotionMapper.InstallationReceiptRow existing = mapper.findInstallationReceipt(
                access.appId(), key);
        if (existing == null) {
            mapper.insertInstallation(
                    MybatisPlusIdGenerator.nextId(), access.appId(), bundleId, access.operationTenantId(),
                    EnvironmentBindingService.bindingSetDigest(java.util.List.of()), key,
                    bundle.bundleDigest(), access.actor().type().name(), access.actor().id(),
                    access.actor().executionReference(), clock.instant());
            existing = mapper.findInstallationReceipt(access.appId(), key);
        }
        requireMatchingReceipt(existing, bundleId, bundle.bundleDigest(), access.operationTenantId(), access.actor().id());
        return attestedReceipt(existing, targetEnvironmentId, access.appCode());
    }

    @Override
    public Optional<Receipt> findReceipt(
            Long appId,
            Long operationTenantId,
            Long requesterId,
            String requestKey,
            String targetEnvironmentId,
            String targetAppCode
    ) {
        ReleasePromotionMapper.InstallationReceiptRow row = mapper.findInstallationReceipt(
                positive(appId, "appId"), required(requestKey, "requestKey"));
        positive(operationTenantId, "operationTenantId");
        positive(requesterId, "requesterId");
        if (row == null || !requesterId.equals(row.requestedById()) || !operationTenantId.equals(row.operationTenantId())) {
            return Optional.empty();
        }
        return Optional.of(attestedReceipt(row, targetEnvironmentId, targetAppCode));
    }

    private static Receipt attestedReceipt(ReleasePromotionMapper.InstallationReceiptRow row,
            String environment, String appCode) {
        return new Receipt(required(environment, "targetEnvironmentId"), row.id(), InstallationState.valueOf(row.state()),
                new ReceiptProof(appCode, row.requestKey(), row.bundleDigest()));
    }

    private static void requireMatchingReceipt(
            ReleasePromotionMapper.InstallationReceiptRow row,
            Long bundleId,
            String bundleDigest,
            Long operationTenantId,
            Long requesterId
    ) {
        if (row == null || !row.bundleId().equals(bundleId)
                || !row.bundleDigest().equals(bundleDigest)
                || !requesterId.equals(row.requestedById()) || !operationTenantId.equals(row.operationTenantId())) {
            throw new IllegalArgumentException("METADATA_RELEASE_IDEMPOTENCY_CONFLICT");
        }
    }

    private static TargetRecord target(ReleasePromotionMapper.TargetRow row) {
        return new TargetRecord(
                row.id(), row.appId(), row.targetCode(), row.targetEnvironmentId(),
                row.targetAppCode(), URI.create(row.serviceBaseUrl()),
                row.status(), row.versionNo());
    }

    private static PromotionRecord promotion(ReleasePromotionMapper.PromotionRow row) {
        return new PromotionRecord(
                row.id(), row.appId(), row.targetId(), row.bundleId(),
                row.idempotencyKey(), row.targetEnvironmentId(),
                row.targetInstallationId(), row.state(), row.versionNo(), row.deliveryOutcome(),
                row.confirmedReceiptState(), row.confirmedBundleDigest());
    }

    private static String promotionState(InstallationState state) {
        return switch (state) {
            case READY -> "READY";
            case BLOCKED, BINDING_REQUIRED -> "BLOCKED";
            case FAILED -> "FAILED";
            default -> "RECEIVED";
        };
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("METADATA_RELEASE_JSON_INVALID", exception);
        }
    }

    private List<ArtifactRef> readRoots(String value) {
        try {
            return List.copyOf(objectMapper.readValue(value, ROOTS_TYPE));
        } catch (JacksonException exception) {
            throw new IllegalStateException("METADATA_RELEASE_BUNDLE_ROOTS_INVALID", exception);
        }
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must be non-blank and trimmed");
        }
        return value;
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("metadata release promotion requires an active transaction");
        }
    }
}
