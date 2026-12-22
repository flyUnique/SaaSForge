package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository.SandboxPortLeaseRecord;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;

import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.function.Supplier;

public class DefaultSandboxPortLeaseAuthority implements SandboxPortLeaseAuthority {

    private final SandboxInstanceRepository instances;
    private final SandboxPortLeaseRepository leases;
    private final Supplier<Long> idSupplier;
    private final Duration maxCapabilityTtl;
    private final Clock clock;
    private final SandboxPortTargetCodec targetCodec;

    public DefaultSandboxPortLeaseAuthority(
            SandboxInstanceRepository instances,
            SandboxPortLeaseRepository leases,
            Supplier<Long> idSupplier,
            Duration maxCapabilityTtl,
            Clock clock,
            SandboxPortTargetCodec targetCodec
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.leases = Objects.requireNonNull(leases, "leases must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.maxCapabilityTtl = requirePositive(maxCapabilityTtl, "maxCapabilityTtl");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.targetCodec = Objects.requireNonNull(targetCodec, "targetCodec must not be null");
    }

    @Override
    @Transactional
    public SandboxPortLeaseView expose(
            SandboxProviderRequestContext context,
            SandboxProviderPortTarget target,
            SandboxPortPolicy policy
    ) {
        SandboxProviderRequestContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        SandboxProviderPortTarget requiredTarget = Objects.requireNonNull(target, "target must not be null");
        SandboxPortPolicy requiredPolicy = Objects.requireNonNull(policy, "policy must not be null");
        SandboxInstance instance = requireCurrentInstance(requiredContext);
        requireCurrentTarget(instance, requiredTarget);
        Instant now = clock.instant();
        // timestamptz stores microseconds; authenticate exactly the persisted value.
        Instant expiresAt = cappedExpiresAt(instance, requiredPolicy, now).truncatedTo(ChronoUnit.MICROS);
        Long leasePk = nextId();
        String leaseId = "sandbox-port-" + leasePk;
        var storedTarget = targetCodec.encode(new SandboxPortTargetCodec.Context(
                instance.scope(), instance.id(), requiredContext.operationIdentity().operationId(), leaseId,
                instance.providerCode(), instance.providerBindingDigest(), instance.providerSessionDigest().orElseThrow(),
                instance.providerSessionVersion(), expiresAt), requiredTarget);
        leases.insert(new SandboxPortLeaseRecord(
                leasePk,
                instance.scope(),
                instance.id(),
                requiredContext.operationIdentity().operationId(),
                instance.providerCode(),
                instance.providerBindingDigest(),
                instance.providerSessionDigest().orElseThrow(),
                instance.providerSessionVersion(),
                leaseId,
                storedTarget.payload(),
                expiresAt,
                null,
                now,
                now,
                0L
        ));
        return new SandboxPortLeaseView(leaseId, requiredTarget.port(), expiresAt);
    }

    @Override
    @Transactional(readOnly = true)
    public SandboxPortLeaseView resolve(
            SandboxProviderRequestContext context,
            SandboxPortLeaseReference lease
    ) {
        SandboxProviderRequestContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        SandboxPortLeaseReference requiredLease = Objects.requireNonNull(lease, "lease must not be null");
        SandboxInstance instance = requireCurrentInstance(requiredContext);
        SandboxPortLeaseRecord record = leases.findActiveByLeaseId(
                        requiredContext.scope(),
                        requiredContext.operationIdentity().sandboxId(),
                        requiredLease.leaseId())
                .orElseThrow(() -> new SandboxLeaseLostException("sandbox port lease is unavailable"));
        if (!record.scope().equals(instance.scope()) || !record.sandboxId().equals(instance.id())
                || !record.leaseId().equals(requiredLease.leaseId()) || record.revokedAt() != null) {
            throw new SandboxLeaseLostException("sandbox port lease identity is stale");
        }
        if (!record.expiresAt().isAfter(clock.instant())) {
            throw new SandboxLeaseLostException("sandbox port lease has expired");
        }
        if (!record.providerCode().equals(instance.providerCode())
                || !record.providerBindingDigest().equals(instance.providerBindingDigest())) {
            throw new SandboxLeaseLostException("sandbox port lease provider binding is stale");
        }
        if (record.providerSessionVersion() != instance.providerSessionVersion()) {
            throw new SandboxLeaseLostException("sandbox port lease session version is stale");
        }
        if (!instance.providerSessionDigest().filter(record.providerSessionDigest()::equals).isPresent()) {
            throw new SandboxLeaseLostException("sandbox port lease session digest is stale");
        }
        SandboxProviderPortTarget target;
        try {
            target = targetCodec.decode(new SandboxPortTargetCodec.Context(
                    record.scope(), record.sandboxId(), record.operationId(), record.leaseId(), record.providerCode(),
                    record.providerBindingDigest(), record.providerSessionDigest(), record.providerSessionVersion(), record.expiresAt()),
                    new SandboxPortTargetCodec.StoredTarget(record.targetPayload()));
        } catch (IllegalArgumentException ex) {
            throw new SandboxLeaseLostException("sandbox port target cannot be authenticated");
        }
        requireCurrentTarget(instance, target);
        return new SandboxPortLeaseView(record.leaseId(), target.port(), record.expiresAt());
    }

    @Override
    @Transactional
    public SandboxProviderOperationResult revoke(
            SandboxProviderRequestContext context,
            SandboxPortLeaseReference lease
    ) {
        SandboxProviderRequestContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        SandboxPortLeaseReference requiredLease = Objects.requireNonNull(lease, "lease must not be null");
        requireCurrentInstance(requiredContext);
        SandboxPortLeaseRecord record = leases.findActiveByLeaseId(
                        requiredContext.scope(),
                        requiredContext.operationIdentity().sandboxId(),
                        requiredLease.leaseId())
                .orElseThrow(() -> new SandboxLeaseLostException("sandbox port lease is unavailable"));
        Instant now = clock.instant();
        SandboxPortLeaseRecord revoked = new SandboxPortLeaseRecord(
                record.id(),
                record.scope(),
                record.sandboxId(),
                record.operationId(),
                record.providerCode(),
                record.providerBindingDigest(),
                record.providerSessionDigest(),
                record.providerSessionVersion(),
                record.leaseId(),
                record.targetPayload(),
                record.expiresAt(),
                now,
                record.createdAt(),
                now,
                record.versionNo()
        );
        if (!leases.updateIfVersionMatches(revoked, record.versionNo())) {
            throw new SandboxLeaseLostException("sandbox port lease revoke lost the persistence race");
        }
        return new SandboxProviderOperationResult.Completed(
                new SandboxProviderResultPayload.Empty(),
                new SandboxProviderReceipt("sandbox-port-revoked-" + record.leaseId(), now),
                new SandboxProviderSessionUpdate.Unchanged()
        );
    }

    private SandboxInstance requireCurrentInstance(SandboxProviderRequestContext context) {
        SandboxInstance instance = instances.findById(
                        context.scope(),
                        context.operationIdentity().sandboxId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(context.operationIdentity().sandboxId()));
        if (!Objects.equals(instance.providerBindingDigest(), context.preparedBinding().digest())) {
            throw new SandboxProtocolException("sandbox port context binding digest is stale");
        }
        if (!instance.hasProtectedProviderSession()) {
            throw new SandboxLeaseLostException("sandbox port context requires an active provider session");
        }
        if (instance.fencingToken() != context.fencingToken()) {
            throw new SandboxLeaseLostException("sandbox port context fence is stale");
        }
        instance.requireOperationAllowed(context.operationIdentity().operationType(), false);
        return instance;
    }

    private Instant cappedExpiresAt(SandboxInstance instance, SandboxPortPolicy policy, Instant now) {
        Duration requested = policy.capabilityTtl();
        Duration remainingSandboxTtl = Duration.between(now, instance.expiresAt());
        Duration capped = min(requested, min(maxCapabilityTtl, remainingSandboxTtl));
        if (capped.isZero() || capped.isNegative()) {
            throw new SandboxLeaseLostException("sandbox has no remaining lease ttl");
        }
        return now.plus(capped);
    }

    private static Duration min(Duration left, Duration right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static void requireCurrentTarget(SandboxInstance instance, SandboxProviderPortTarget target) {
        if (instance.providerInstanceReference().filter(target.instance()::equals).isEmpty()) {
            throw new SandboxLeaseLostException("sandbox port target instance is stale");
        }
    }

    private Long nextId() {
        Long id = idSupplier.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("sandbox id supplier returned an invalid id");
        }
        return id;
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

}
