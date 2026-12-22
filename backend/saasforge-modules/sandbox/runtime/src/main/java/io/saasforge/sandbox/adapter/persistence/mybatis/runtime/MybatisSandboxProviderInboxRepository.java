package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderEventAcceptance;
import io.saasforge.sandbox.port.SandboxProviderInboxRepository;

import java.time.Instant;
import java.util.Objects;

public final class MybatisSandboxProviderInboxRepository implements SandboxProviderInboxRepository {

    private final SandboxProviderInboxMapper mapper;

    public MybatisSandboxProviderInboxRepository(SandboxProviderInboxMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public SandboxProviderEventAcceptance bindOrLoad(
            SandboxRuntimeScope scope,
            String providerCode,
            String providerBindingDigest,
            Long sandboxId,
            String capabilityNonceDigest,
            long sequence,
            String providerEventId,
            String canonicalEventDigest,
            Long operationId,
            long fencingToken,
            Instant receivedAt
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        String requiredProviderCode = requireText(providerCode, "providerCode");
        String requiredProviderBindingDigest = requireDigest(providerBindingDigest, "providerBindingDigest");
        Long requiredSandboxId = requirePositive(sandboxId, "sandboxId");
        String requiredCapabilityNonceDigest = requireDigest(capabilityNonceDigest, "capabilityNonceDigest");
        long requiredSequence = requirePositive(sequence, "sequence");
        String requiredProviderEventId = requireText(providerEventId, "providerEventId");
        String requiredCanonicalEventDigest = requireDigest(canonicalEventDigest, "canonicalEventDigest");
        Long requiredOperationId = requirePositive(operationId, "operationId");
        long requiredFencingToken = requireNonNegative(fencingToken, "fencingToken");
        Instant requiredReceivedAt = Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        SandboxProviderInboxEntity entity = new SandboxProviderInboxEntity();
        entity.id = IdWorker.getId();
        entity.tenantId = requiredScope.tenantId();
        entity.sourceAppId = requiredScope.sourceAppId();
        entity.providerCode = requiredProviderCode;
        entity.providerBindingDigest = requiredProviderBindingDigest;
        entity.sandboxId = requiredSandboxId;
        entity.capabilityNonceDigest = requiredCapabilityNonceDigest;
        entity.sequenceNo = requiredSequence;
        entity.providerEventId = requiredProviderEventId;
        entity.canonicalEventDigest = requiredCanonicalEventDigest;
        entity.operationId = requiredOperationId;
        entity.fencingToken = requiredFencingToken;
        entity.acceptanceStatus = "ACCEPTED";
        entity.acceptedAt = requiredReceivedAt;
        entity.createdAt = requiredReceivedAt;
        if (mapper.insertIgnore(entity) == 1) {
            return SandboxProviderEventAcceptance.acceptedNew();
        }
        SandboxProviderInboxEntity existing = findByCapabilitySlot(
                requiredScope,
                requiredProviderCode,
                requiredProviderBindingDigest,
                requiredSandboxId,
                requiredCapabilityNonceDigest,
                requiredSequence
        );
        if (existing == null) {
            existing = findByProviderEvent(
                    requiredScope,
                    requiredProviderCode,
                    requiredProviderBindingDigest,
                    requiredSandboxId,
                    requiredProviderEventId
            );
        }
        if (existing == null) {
            return SandboxProviderEventAcceptance.rejected(new SandboxError(
                    "SANDBOX_PROVIDER_EVENT_CONFLICT",
                    SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                    "provider event conflict could not be loaded",
                    true
            ));
        }
        return replayDecision(
                existing,
                requiredCapabilityNonceDigest,
                requiredSequence,
                requiredProviderEventId,
                requiredCanonicalEventDigest,
                requiredOperationId,
                requiredFencingToken
        );
    }

    private SandboxProviderInboxEntity findByCapabilitySlot(
            SandboxRuntimeScope scope,
            String providerCode,
            String providerBindingDigest,
            Long sandboxId,
            String capabilityNonceDigest,
            long sequence
    ) {
        return mapper.selectOne(Wrappers.query(new SandboxProviderInboxEntity())
                .eq("tenant_id", scope.tenantId())
                .eq("source_app_id", scope.sourceAppId())
                .eq("provider_code", providerCode)
                .eq("provider_binding_digest", providerBindingDigest)
                .eq("sandbox_id", sandboxId)
                .eq("capability_nonce_digest", capabilityNonceDigest)
                .eq("sequence_no", sequence));
    }

    private SandboxProviderInboxEntity findByProviderEvent(
            SandboxRuntimeScope scope,
            String providerCode,
            String providerBindingDigest,
            Long sandboxId,
            String providerEventId
    ) {
        return mapper.selectOne(Wrappers.query(new SandboxProviderInboxEntity())
                .eq("tenant_id", scope.tenantId())
                .eq("source_app_id", scope.sourceAppId())
                .eq("provider_code", providerCode)
                .eq("provider_binding_digest", providerBindingDigest)
                .eq("sandbox_id", sandboxId)
                .eq("provider_event_id", providerEventId));
    }

    private static SandboxProviderEventAcceptance replayDecision(
            SandboxProviderInboxEntity existing,
            String capabilityNonceDigest,
            long sequence,
            String providerEventId,
            String canonicalEventDigest,
            Long operationId,
            long fencingToken
    ) {
        boolean same = Objects.equals(existing.capabilityNonceDigest, capabilityNonceDigest)
                && Objects.equals(existing.sequenceNo, sequence)
                && Objects.equals(existing.providerEventId, providerEventId)
                && Objects.equals(existing.canonicalEventDigest, canonicalEventDigest)
                && Objects.equals(existing.operationId, operationId)
                && Objects.equals(existing.fencingToken, fencingToken);
        return same
                ? SandboxProviderEventAcceptance.acceptedDuplicate()
                : SandboxProviderEventAcceptance.rejected(new SandboxError(
                        "SANDBOX_PROVIDER_EVENT_REPLAY",
                        SandboxErrorCategory.PERMANENT,
                        "provider event replay rejected",
                        false
                ));
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static long requirePositive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
