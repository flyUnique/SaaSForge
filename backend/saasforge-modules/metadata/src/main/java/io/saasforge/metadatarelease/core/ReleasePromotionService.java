package io.saasforge.metadatarelease.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.BundleHistoryRecord;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.PromotionRecord;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.TargetIdentity;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class ReleasePromotionService {

    public static final String BUNDLE_WRITE = "metadata-release:bundle:write";
    public static final String BUNDLE_READ = "metadata-release:bundle:read";
    public static final String BUNDLE_PUSH = "metadata-release:bundle:push";
    public static final String TARGET_READ = "metadata-release:target:read";
    public static final String TARGET_WRITE = "metadata-release:target:write";
    public static final String RECEIVER_RECEIVE = "metadata-release:receiver:receive";
    public static final String RECEIVER_READ = "metadata-release:receiver:read";

    private final ReleaseBundleService bundles;
    private final ReleaseInstallationRepository installations;
    private final ReleasePromotionRepository repository;
    private final ReleaseTransportPort transport;
    private final TransactionOperations transactions;
    private final String environmentId;
    private final ReleaseTargetRegistrationPort registration;

    public ReleasePromotionService(
            ReleaseBundleService bundles,
            ReleaseInstallationRepository installations,
            ReleasePromotionRepository repository,
            ReleaseTransportPort transport,
            TransactionOperations transactions,
            String environmentId,
            ReleaseTargetRegistrationPort registration
    ) {
        this.bundles = Objects.requireNonNull(bundles, "bundles");
        this.installations = Objects.requireNonNull(installations, "installations");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.environmentId = requireText(environmentId, "environmentId");
        this.registration = Objects.requireNonNull(registration, "registration");
    }

    public List<io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor> resourceTypes(ReleaseAccess access) {
        requirePermission(access, BUNDLE_READ);
        return bundles.resourceTypes();
    }

    public BundleRecord createBundle(ReleaseAccess access, List<ExportRequest> roots) {
        requirePermission(access, BUNDLE_WRITE);
        ReleaseBundle bundle = bundles.freeze(access, roots);
        Long id = transactions.execute(status -> repository.saveBundle(access, bundle, null));
        return new BundleRecord(id, bundle);
    }

    public ReleaseBundle getBundle(ReleaseAccess access, Long bundleId) {
        requirePermission(access, BUNDLE_READ);
        return installations.loadBundle(access.appId(), positive(bundleId, "bundleId"));
    }

    public BundleHistoryPage bundleHistory(ReleaseAccess access, int limit, Long beforeId) {
        requirePermission(access, BUNDLE_READ);
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("METADATA_RELEASE_HISTORY_LIMIT_INVALID");
        }
        if (beforeId != null) {
            positive(beforeId, "beforeId");
        }
        List<BundleHistoryRecord> fetched = repository.findBundleHistory(access.appId(), limit + 1, beforeId);
        boolean hasMore = fetched.size() > limit;
        List<BundleHistoryRecord> items = fetched.subList(0, Math.min(limit, fetched.size()));
        return new BundleHistoryPage(items, hasMore ? items.get(items.size() - 1).id() : null);
    }

    public TargetRecord createTarget(ReleaseAccess access, String targetCode, String targetEnvironmentId,
            URI serviceBaseUri, Long credentialId) {
        requirePermission(access, TARGET_WRITE);
        requireOutsideTransaction();
        return registration.create(access, targetCode, targetEnvironmentId, serviceBaseUri,
                positive(credentialId, "credentialId"));
    }

    public TargetRecord replaceTargetCredential(ReleaseAccess access, Long targetId, long expectedVersion, Long credentialId) {
        requirePermission(access, TARGET_WRITE);
        requireOutsideTransaction();
        TargetRecord target = repository.findTarget(access.appId(), positive(targetId, "targetId"))
                .filter(value -> "ACTIVE".equals(value.status()))
                .orElseThrow(() -> new IllegalArgumentException("METADATA_RELEASE_TARGET_NOT_FOUND"));
        if (target.versionNo() != expectedVersion) {
            throw new ApplicationException(ErrorType.CONFLICT,
                    "METADATA_RELEASE_TARGET_VERSION_CONFLICT", "目标配置已变更，请刷新后重试");
        }
        return registration.replace(access, target, positive(credentialId, "credentialId"));
    }

    public TargetIdentity receiverIdentity(ReleaseAccess access) {
        requireReceiver(access, RECEIVER_RECEIVE);
        return new TargetIdentity(environmentId, access.appCode());
    }

    public List<TargetRecord> targets(ReleaseAccess access) {
        requirePermission(access, TARGET_READ);
        return repository.findTargets(access.appId());
    }

    public TargetPage targetPage(ReleaseAccess access, int pageNo, int pageSize) {
        requirePermission(access, TARGET_READ);
        validatePage(pageNo, pageSize);
        return new TargetPage(repository.findTargetPage(access.appId(),
                (long) (pageNo - 1) * pageSize, pageSize), repository.countTargets(access.appId()));
    }

    public Receipt push(
            ReleaseAccess access,
            Long bundleId,
            Long targetId,
            String idempotencyKey
    ) {
        requirePermission(access, BUNDLE_PUSH);
        requireOutsideTransaction();
        Long requiredBundleId = positive(bundleId, "bundleId");
        Long requiredTargetId = positive(targetId, "targetId");
        String key = requireKey(idempotencyKey);
        TargetRecord target = repository.findTarget(access.appId(), requiredTargetId)
                .filter(value -> "ACTIVE".equals(value.status()))
                .orElseThrow(() -> new IllegalArgumentException(
                        "METADATA_RELEASE_TARGET_NOT_FOUND"));
        if (!access.appCode().equals(target.targetAppCode())) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_APP_MISMATCH");
        }
        ReleaseBundle bundle = installations.loadBundle(access.appId(), requiredBundleId);
        bundles.verifySource(access, bundle);
        PromotionRecord promotion = transactions.execute(status -> repository.preparePromotion(
                access, requiredTargetId, requiredBundleId, key,
                target.targetEnvironmentId()));
        Publication publication = new Publication(access, target, promotion, bundle, promotion.targetInstallationId());
        if ("CONFLICT".equals(promotion.deliveryOutcome())) {
            registration.requireLocalReplay(publication);
            registration.retireDrained(publication);
            throw receiptConflict();
        }
        var completed = promotion.completedReceipt(target.targetAppCode(), bundle.bundleDigest());
        if (completed.isPresent()) {
            registration.requireLocalReplay(publication);
            registration.retireDrained(publication);
            return completed.orElseThrow();
        }
        Receipt receipt;
        try {
            receipt = promotion.targetInstallationId() == null
                    ? transport.push(publication, bundle, key) : transport.lookup(publication, key);
        } catch (ReleaseTargetRejectedException rejected) {
            Object httpStatus = rejected.details().get("targetHttpStatus");
            if ((Integer.valueOf(400).equals(httpStatus) || Integer.valueOf(409).equals(httpStatus))
                    && "METADATA_RELEASE_IDEMPOTENCY_CONFLICT".equals(rejected.details().get("targetErrorCode"))) {
                throw settleConflict(publication);
            }
            throw rejected;
        }
        if (!target.targetEnvironmentId().equals(receipt.targetEnvironmentId())) {
            throw ReleaseTargetIdentityConflictException.environmentMismatch();
        }
        var proof = receipt.proof();
        if (proof == null || !target.targetAppCode().equals(proof.targetAppCode()) || !key.equals(proof.requestKey())) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_RECEIPT_PROOF_INVALID");
        }
        if (!bundle.bundleDigest().equals(proof.bundleDigest())) throw settleConflict(publication);
        if (promotion.targetInstallationId() != null && !promotion.targetInstallationId().equals(receipt.installationId())) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_INSTALLATION_MISMATCH");
        }
        if (promotion.targetInstallationId() == null) {
            transactions.executeWithoutResult(status -> repository.recordPromotionReceipt(access, promotion.id(), receipt));
        }
        Publication withReceipt = new Publication(access, target, promotion, bundle, receipt.installationId());
        for (var artifact : bundle.artifacts()) {
            for (var attachment : artifact.attachments()) {
                try (var content = bundles.openSourceAttachment(access, artifact, attachment)) {
                    var acknowledgement = transport.pushAttachment(withReceipt, receipt.installationId(), artifact.ref(),
                            attachment, content, bundles.attachmentMaxBytes(artifact));
                    if (!artifact.ref().portableDigest().equals(acknowledgement.artifactDigest())
                            || !attachment.logicalKey().equals(acknowledgement.logicalKey())
                            || !attachment.checksumSha256().equals(acknowledgement.checksumSha256())) {
                        throw new IllegalStateException("METADATA_RELEASE_ATTACHMENT_RECEIPT_MISMATCH");
                    }
                } catch (IOException failure) {
                    throw new IllegalStateException("METADATA_RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
                }
            }
        }
        transactions.executeWithoutResult(status -> repository.completePromotion(access, promotion.id(), receipt));
        registration.retireDrained(withReceipt);
        return receipt;
    }

    private ApplicationException settleConflict(Publication publication) {
        transactions.executeWithoutResult(status -> repository.recordPromotionConflict(publication.access(), publication.promotion().id()));
        registration.retireDrained(publication);
        return receiptConflict();
    }

    private static ApplicationException receiptConflict() {
        return new ApplicationException(ErrorType.CONFLICT, "METADATA_RELEASE_IDEMPOTENCY_CONFLICT",
                "该推送请求与目标已有发布记录冲突");
    }

    public Receipt receive(
            ReleaseAccess access,
            ReleaseBundle bundle,
            String idempotencyKey
    ) {
        requireReceiver(access, RECEIVER_RECEIVE);
        bundles.verify(access, bundle);
        validateTargetScope(access, bundle);
        Set<String> domains = bundle.artifacts().stream()
                .map(value -> value.ref().originDomain()).collect(Collectors.toSet());
        if (domains.size() != 1) {
            throw new IllegalArgumentException("METADATA_RELEASE_ORIGIN_DOMAIN_AMBIGUOUS");
        }
        String domain = domains.iterator().next();
        String key = requireKey(idempotencyKey);
        return transactions.execute(status -> {
            Long originId = repository.resolveOrigin(access, domain);
            return repository.receive(access, originId, bundle, key, environmentId);
        });
    }

    public Receipt lookupReceipt(ReleaseAccess access, String idempotencyKey) {
        requireReceiver(access, RECEIVER_READ);
        return repository.findReceipt(
                        access.appId(), access.operationTenantId(), access.actor().id(), requireKey(idempotencyKey), environmentId, access.appCode())
                .orElseThrow(() -> new IllegalArgumentException(
                        "METADATA_RELEASE_RECEIPT_NOT_FOUND"));
    }

    private static void validateTargetScope(ReleaseAccess access, ReleaseBundle bundle) {
        Objects.requireNonNull(bundle, "bundle");
        for (ArtifactRef ref : bundle.artifacts().stream().map(value -> value.ref()).toList()) {
            if ("APP".equals(ref.key().metadataScope())
                    && !access.appCode().equals(ref.key().appCode())) {
                throw new IllegalArgumentException("METADATA_RELEASE_TARGET_APP_MISMATCH");
            }
        }
    }

    private static void requireReceiver(ReleaseAccess access, String permission) {
        requireActorPermission(access, permission);
        if (access.securityContext().authMethod() != AuthenticationMethod.API_KEY
                || access.actor().type() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("METADATA_RELEASE_RECEIVER_AUTH_REQUIRED");
        }
    }

    private static void requirePermission(ReleaseAccess access, String permission) {
        Objects.requireNonNull(access, "access");
        if (access.securityContext().authMethod() != AuthenticationMethod.BEARER) {
            throw new IllegalArgumentException("METADATA_RELEASE_PERMISSION_DENIED");
        }
        requireActorPermission(access, permission);
    }

    private static void requireActorPermission(ReleaseAccess access, String permission) {
        Objects.requireNonNull(access, "access");
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission(permission)) {
            throw new IllegalArgumentException("METADATA_RELEASE_PERMISSION_DENIED");
        }
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String requireKey(String value) {
        if (value == null || !value.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new IllegalArgumentException("METADATA_RELEASE_IDEMPOTENCY_KEY_INVALID");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must be non-blank and trimmed");
        }
        return value;
    }

    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("RELEASE_PROMOTION_EXTERNAL_IO_IN_TRANSACTION");
        }
    }

    /** Issued only after the owning source service has authorized and prepared the actual promotion. */
    public static final class Publication implements ReleaseTransportPort.Execution {
        private final ReleaseAccess access;
        private final TargetRecord target;
        private final PromotionRecord promotion;
        private final ReleaseBundle bundle;
        private final Long installationId;

        private Publication(ReleaseAccess access, TargetRecord target, PromotionRecord promotion,
                ReleaseBundle bundle, Long installationId) {
            this.access = access;
            this.target = target;
            this.promotion = promotion;
            this.bundle = bundle;
            this.installationId = installationId;
        }

        @Override public ReleaseAccess access() { return access; }
        @Override public TargetRecord target() { return target; }
        public PromotionRecord promotion() { return promotion; }
        public Long installationId() { return installationId; }

        public boolean authorizesBundle(ReleaseBundle value) { return bundle.equals(value); }

        public boolean authorizesAttachment(ArtifactRef source, PortableAttachment descriptor) {
            return bundle.artifacts().stream().anyMatch(artifact ->
                    artifact.ref().equals(source) && artifact.attachments().contains(descriptor));
        }

        public boolean permits(ReleaseTransportPort.Request request) {
            return switch (request.operation()) {
                case IDENTITY -> true;
                case PUSH -> installationId == null && promotion.idempotencyKey().equals(request.idempotencyKey());
                case LOOKUP -> promotion.idempotencyKey().equals(request.idempotencyKey());
                case ATTACHMENT -> installationId != null && installationId.equals(request.installationId())
                        && bundle.artifacts().stream().anyMatch(artifact ->
                            artifact.ref().portableDigest().equals(request.artifactDigest())
                            && artifact.attachments().stream().anyMatch(attachment ->
                                attachment.logicalKey().equals(request.attachmentKey())));
            };
        }
    }

    public record BundleRecord(Long id, ReleaseBundle bundle) {
        public BundleRecord {
            positive(id, "id");
            Objects.requireNonNull(bundle, "bundle");
        }
    }

    public record BundleHistoryPage(List<BundleHistoryRecord> items, Long nextBeforeId) {
        public BundleHistoryPage {
            items = List.copyOf(items);
        }
    }

    public record TargetPage(List<TargetRecord> items, long total) {
        public TargetPage {
            items = List.copyOf(items);
        }
    }

    private static void validatePage(int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("METADATA_RELEASE_PAGE_INVALID");
        }
    }
}
