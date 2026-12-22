package io.saasforge.file.application;

import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation.Ownership;
import io.saasforge.file.domain.StorageWriteObligation.WireResult;
import io.saasforge.file.domain.StorageWriteObligation.Cleanup;
import io.saasforge.file.domain.StorageWriteObligation.Dispatch;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.StorageObjectCleanupGuard;
import io.saasforge.file.port.StorageWriteRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Unactivated persistence seam for file-owned write effects. No network or credential authority.
 * Independent facts survive business rollback; adoption joins that business transaction atomically.
 */
public final class StorageWriteLifecycle {
    private static final String DIRECT_NO_WIRE = "MANAGED_DIRECT_NO_WIRE";
    private final StorageWriteRepository repository;
    private final StorageObjectCleanupGuard cleanupGuard;
    private final TransactionTemplate independent;
    private final TransactionTemplate suspended;
    private final TransactionTemplate participating;

    public StorageWriteLifecycle(StorageWriteRepository repository, PlatformTransactionManager manager,
                                 StorageObjectCleanupGuard cleanupGuard) {
        this.repository = Objects.requireNonNull(repository);
        this.cleanupGuard = Objects.requireNonNull(cleanupGuard);
        independent = new TransactionTemplate(Objects.requireNonNull(manager));
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        suspended = new TransactionTemplate(manager);
        suspended.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        participating = new TransactionTemplate(manager);
        participating.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    /** Caller already authorized this explicit PLATFORM registration; never infer it from an App. */
    public void registerTarget(Target target, Execution platform) {
        if (platform.sourceAppId() != null) throw new IllegalArgumentException("explicit PLATFORM registration required");
        independent.executeWithoutResult(status -> repository.registerTarget(target, platform));
    }

    public StorageWriteObligation reserve(Identity identity, Execution actor) {
        return reserve(identity, actor, () -> () -> {});
    }

    StorageWriteObligation reserve(Identity identity, Execution actor, Supplier<DirectFileStorageAuthority.Admission> ownerAdmission) {
        requireScope(identity, actor);
        Objects.requireNonNull(ownerAdmission);
        return independent.execute(status -> {
            var admission = ownerAdmission.get();
            repository.globalTarget(identity.targetRevisionId());
            admission.requireLive();
            repository.reserve(identity, actor);
            var stored = locked(identity);
            // The insert or owner lock can itself block. A late reservation must roll back.
            admission.requireLive();
            if (!stored.requestedBy().equals(actor)) throw new IllegalStateException("original write execution conflict");
            return stored;
        });
    }

    /** Call before allocating a new file for a caller-provided stable key. Never re-send an admitted result. */
    public Optional<StorageWriteObligation> findByIdempotency(Execution actor, String idempotencyKey) {
        if (actor.sourceAppId() == null) throw new IllegalArgumentException("APP execution required");
        if (idempotencyKey == null) return Optional.empty();
        if (idempotencyKey.isBlank()) throw new IllegalArgumentException("nonblank idempotency key required");
        return repository.findByIdempotency(actor, idempotencyKey);
    }

    /** Existing retention can enumerate both cleanup and unresolved reconciliation obligations; discovery grants no IO. */
    public List<StorageWriteObligation> findPending(Execution execution, Instant cutoff, Long afterId, int limit) {
        if (execution.sourceAppId() == null || execution.actorType() != FileActorType.SYSTEM
                || cutoff == null || limit < 1 || limit > 500 || (afterId != null && afterId <= 0))
            throw new IllegalArgumentException("scoped SYSTEM retention query required");
        return repository.findPending(execution.tenantId(), execution.sourceAppId(), cutoff, afterId, limit);
    }

    public List<StorageWriteObligation> findOrphans(Long tenantId, Long appId, Instant cutoff, Instant afterTime, Long afterFileId, int limit) {
        if (tenantId == null || tenantId <= 0 || appId == null || appId <= 0 || cutoff == null
                || limit < 1 || limit > 500 || (afterTime == null) != (afterFileId == null))
            throw new IllegalArgumentException("Scoped retention cursor required");
        return repository.findOrphans(tenantId, appId, cutoff, afterTime, afterFileId, limit);
    }

    /** Adopted objects remain owned by the original durable file tombstone, never the orphan state machine. */
    public void requireAdoptedDeletion(Identity identity) {
        independent.executeWithoutResult(status -> checkAdoptedDeletion(identity));
    }

    /** Recheck the original tombstone/owner fence inside the vault admission transaction. */
    public void requireAdoptedDeletionInTransaction(Identity identity) {
        participate(() -> checkAdoptedDeletion(identity));
    }

    private void checkAdoptedDeletion(Identity identity) {
        var row = locked(identity);
        if (row.ownership() != Ownership.ADOPTED) throw new IllegalStateException("Adopted file deletion required");
        requireDrained(row);
        cleanupGuard.requireCleanupAllowed(row);
    }

    StorageWriteObligation lockForDirectRecovery(Identity identity) {
        return participating.execute(status -> locked(identity));
    }

    public StorageWriteObligation find(Identity identity) {
        return repository.find(identity, false).filter(row -> row.identity().equals(identity))
                .orElseThrow(() -> new IllegalStateException("exact storage obligation unavailable"));
    }

    public Optional<StorageWriteObligation> findOriginalByFileForInternalExecution(Long ownerTenantId, Long fileId) {
        if (ownerTenantId == null || ownerTenantId <= 0 || fileId == null || fileId <= 0)
            throw new IllegalArgumentException("exact physical file owner required");
        return repository.findOriginalByFileForInternalExecution(ownerTenantId, fileId);
    }

    /** Acquire before any file/binding row lock; the caller transaction retains this lock. */
    public void lockOwner(Identity identity) {
        participating.executeWithoutResult(status -> {
            var row = locked(identity);
            if (row.ownership() == Ownership.CLEANUP_CLAIMED || row.ownership() == Ownership.CLEANED)
                throw new IllegalStateException("original object is owned by cleanup");
        });
    }

    /** One wire admission only. Repeating even the same request is not permission to replay an effect. */
    public Dispatch admit(Identity identity, Execution actor, Duration duration) {
        return admit(identity, actor, duration, null);
    }

    Dispatch admitOwnedDirect(Identity identity, Execution actor, Duration duration,
            Supplier<DirectFileStorageAuthority.Admission> ownerAdmission) {
        if (identity.mode() != Mode.DIRECT) throw new IllegalArgumentException("Owned direct write required");
        return admit(identity, actor, duration, Objects.requireNonNull(ownerAdmission));
    }

    private Dispatch admit(Identity identity, Execution actor, Duration duration,
            Supplier<DirectFileStorageAuthority.Admission> ownerAdmission) {
        requireScope(identity, actor);
        if (duration == null || duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofMinutes(1)) > 0)
            throw new IllegalArgumentException("bounded dispatch duration required");
        return independent.execute(status -> {
            var admission = ownerAdmission == null ? null : ownerAdmission.get();
            var row = locked(identity);
            if (!row.requestedBy().equals(actor) || row.ownership() != Ownership.UNADOPTED)
                throw new IllegalStateException("write already admitted or no longer owned");
            var now = repository.now();
            if (admission != null) admission.requireLive();
            if (row.dispatchToken() != null) {
                if (ownerAdmission == null || row.wireStartedAt() != null || row.wireResult() != WireResult.NONE
                        || row.drainedAt() != null || !row.dispatchDeadline().isAfter(now))
                    throw new IllegalStateException("original write requires reconciliation");
                return new Dispatch(identity, row.target(), row.dispatchToken());
            }
            if (identity.presignExpiresAt() != null && !identity.presignExpiresAt().isAfter(now))
                throw new IllegalStateException("presign expired before admission");
            var token = UUID.randomUUID();
            var deadline = now.plus(duration);
            if (identity.presignExpiresAt() != null && identity.presignExpiresAt().isBefore(deadline)) deadline = identity.presignExpiresAt();
            repository.admit(identity, token, deadline);
            if (admission != null) admission.requireLive();
            return new Dispatch(identity, row.target(), token);
        });
    }

    /**
     * Consumes a DIRECT wire start exactly once. Presign checks remain repeatable inside this bounded
     * permit; later fresh signing permits must be separately authorized within the original max window.
     * This independent claim is for the controlled owner adapter. A vault transaction must perform the
     * equivalent participating claim after its live credential check, never call this REQUIRES_NEW
     * method while already holding the obligation row.
     */
    public void requireWriteDispatch(Dispatch dispatch, Execution actor) {
        independent.executeWithoutResult(status -> checkWriteDispatch(dispatch, actor));
    }

    /**
     * Called by the scoped consumer's confirmAppDispatch after live credential checks. The caller
     * must already hold the owner lock before taking credential locks. This claim joins the same
     * writable transaction, so a failed vault admission cannot leave a committed wire start.
     * This proves only owner eligibility; the caller still verifies the actual live execution.
     */
    public void requireWriteDispatchInTransaction(Dispatch dispatch, Execution actor) {
        participate(() -> checkWriteDispatch(dispatch, actor));
    }

    /** Candidates are scoped by the current File owner coordinates. The caller still verifies the parsed business owner. */
    public List<String> findOpenSystemDirectReferences(Identity current, String encodedOwnerPrefix, String executionReferencePrefix) {
        return repository.findOpenSystemDirectReferences(current, encodedOwnerPrefix, executionReferencePrefix, DIRECT_NO_WIRE);
    }

    private void checkWriteDispatch(Dispatch dispatch, Execution actor) {
        requireScope(dispatch.identity(), actor);
        var row = dispatch(dispatch);
        var now = repository.now();
        if (!row.requestedBy().equals(actor) || row.ownership() != Ownership.UNADOPTED || row.drainedAt() != null
                || !row.dispatchDeadline().isAfter(now)
                || (row.identity().presignExpiresAt() != null && !row.identity().presignExpiresAt().isAfter(now)))
            throw new IllegalStateException("original write dispatch is no longer eligible");
        if (row.identity().mode() == Mode.DIRECT) {
            if (row.wireResult() != WireResult.NONE || row.returnedAt() != null || row.wireStartedAt() != null)
                throw new IllegalStateException("original DIRECT wire permit already consumed");
            repository.startDirectWire(row.identity());
        }
    }

    /** A fresh local owner permit; credential authorization is independently required at every signature. */
    public final class SigningPermit {
        private final Dispatch dispatch;
        private final Execution execution;
        private final Instant deadline;
        private final Instant expiresAt;
        private final Runnable ownerCheck;
        private SigningPermit(Dispatch dispatch, Execution execution, Instant deadline, Instant expiresAt, Runnable ownerCheck) {
            this.dispatch = dispatch; this.execution = execution; this.deadline = deadline; this.expiresAt = expiresAt;
            this.ownerCheck = ownerCheck;
        }
        public Dispatch dispatch() { return dispatch; }
        public Execution execution() { return execution; }
        public Instant expiresAt() { return expiresAt; }
        public Instant deadline() { return deadline; }
    }

    public SigningPermit authorizeSigning(Identity identity, Execution actual, Instant requestedExpiry, Runnable ownerCheck) {
        requireScope(identity, actual);
        return independent.execute(status -> {
            var row = locked(identity);
            var now = repository.now();
            if (identity.mode() == Mode.DIRECT || row.ownership() != Ownership.UNADOPTED || row.drainedAt() != null
                    || requestedExpiry == null || !requestedExpiry.isAfter(now) || !identity.presignExpiresAt().isAfter(now))
                throw new IllegalStateException("Original upload cannot issue another signature");
            ownerCheck.run();
            var expiry = requestedExpiry.isBefore(identity.presignExpiresAt()) ? requestedExpiry : identity.presignExpiresAt();
            var deadline = now.plusSeconds(60).isBefore(expiry) ? now.plusSeconds(60) : expiry;
            UUID token = row.dispatchToken() == null ? UUID.randomUUID() : row.dispatchToken();
            return new SigningPermit(new Dispatch(identity, row.target(), token), actual, deadline, expiry, ownerCheck);
        });
    }

    public void requireSigningDispatch(SigningPermit permit) {
        independent.executeWithoutResult(status -> checkSigningDispatch(permit, () -> { }));
    }

    /** Recheck the exact fresh permit and actual owner execution within final credential admission. */
    public void requireSigningDispatchInTransaction(SigningPermit permit, Runnable ownerCheck) {
        participate(() -> checkSigningDispatch(permit, ownerCheck));
    }

    private void checkSigningDispatch(SigningPermit permit, Runnable ownerCheck) {
        Objects.requireNonNull(permit);
        Objects.requireNonNull(ownerCheck);
        var row = locked(permit.dispatch.identity());
        var now = repository.now();
        if (!row.target().equals(permit.dispatch.target())
                || row.dispatchToken() != null && !row.dispatchToken().equals(permit.dispatch.token())
                || row.identity().mode() == Mode.DIRECT || row.ownership() != Ownership.UNADOPTED || row.drainedAt() != null
                || !permit.deadline.isAfter(now) || !permit.expiresAt.isAfter(now)
                || permit.expiresAt.isAfter(row.identity().presignExpiresAt()))
            throw new IllegalStateException("Fresh signing permit is no longer eligible");
        permit.ownerCheck.run();
        ownerCheck.run();
        if (row.dispatchToken() == null) {
            // For managed signing this transaction is the Vault's final dispatch admission.
            repository.admit(row.identity(), permit.dispatch.token(), permit.deadline);
        }
    }

    public <T> T outsideTransaction(Supplier<T> wire) {
        return suspended.execute(status -> wire.get());
    }

    /** Exact original response may arrive late. The original UNKNOWN result is never rewritten. */
    public void returned(Dispatch dispatch) {
        independent.executeWithoutResult(status -> {
            effect(dispatch);
            repository.returned(dispatch.identity());
        });
    }

    public void unknown(Dispatch dispatch) {
        independent.executeWithoutResult(status -> {
            effect(dispatch);
            repository.unknown(dispatch.identity());
        });
    }

    /** A failed credential admission can leave an admitted intent without any committed DIRECT start. */
    boolean unknownIfStarted(Dispatch dispatch) {
        return Boolean.TRUE.equals(independent.execute(status -> {
            var row = dispatch(dispatch);
            if (row.wireStartedAt() == null || DIRECT_NO_WIRE.equals(row.drainEvidence())) return false;
            repository.unknown(dispatch.identity());
            return true;
        }));
    }

    /** The owning operation has sealed its native handoff and proved that no HTTP request escaped. */
    void recordDirectNoWire(Dispatch dispatch, Execution actor) {
        requireScope(dispatch.identity(), actor);
        independent.executeWithoutResult(status -> {
            var row = dispatch(dispatch);
            if (row.identity().mode() != Mode.DIRECT || !row.requestedBy().equals(actor)
                    || row.wireResult() != WireResult.NONE || row.observedAt() != null || row.returnedAt() != null)
                throw new IllegalStateException("Original DIRECT no-wire evidence conflicts");
            if (row.wireStartedAt() == null) return;
            if (row.drainedAt() == null) repository.drained(row.identity(), actor, DIRECT_NO_WIRE);
            else if (!DIRECT_NO_WIRE.equals(row.drainEvidence())) throw new IllegalStateException("Original drain evidence conflicts");
        });
    }

    /**
     * Called only after the owning adapter positively proves the exact admitted effect has drained.
     * The evidence reference identifies that proof; neither a timeout nor an elapsed lease is proof.
     * This records drainage only, never successful upload or permission to resend.
     */
    public void drained(Dispatch dispatch, Execution reconciler, String evidenceReference) {
        requireScope(dispatch.identity(), reconciler);
        if (evidenceReference == null || evidenceReference.isBlank() || DIRECT_NO_WIRE.equals(evidenceReference))
            throw new IllegalArgumentException("exact drain evidence required");
        independent.executeWithoutResult(status -> {
            var row = effect(dispatch);
            if (row.identity().presignExpiresAt() != null && row.identity().presignExpiresAt().isAfter(repository.now()))
                throw new IllegalStateException("issued upload URL is still valid");
            if (row.drainedAt() == null) repository.drained(row.identity(), reconciler, evidenceReference);
            else if (!Objects.equals(row.drainEvidence(), evidenceReference)) throw new IllegalStateException("drain evidence conflict");
        });
    }

    /** Exact metadata must be obtained under fresh owner and credential authority. */
    public void observed(Dispatch dispatch, ObjectMetadata metadata, Execution actor) {
        requireObservedMetadata(dispatch, metadata, actor);
        independent.executeWithoutResult(status -> {
            var row = effect(dispatch);
            if (row.ownership() != Ownership.UNADOPTED && row.ownership() != Ownership.ADOPTED)
                throw new IllegalStateException("object cleanup already owns obligation");
            recordObserved(row, metadata, actor);
        });
    }

    /** The File owner saves the verified native version and its observation in the same transaction. */
    void observeAndAdoptVersion(Dispatch dispatch, ObjectMetadata metadata, Execution actor, Runnable publishOwner) {
        observeAndAdoptVersion(dispatch, metadata, actor, false, publishOwner);
    }

    void observeAndAdoptVersion(Dispatch dispatch, ObjectMetadata metadata, Execution actor,
            boolean originalBoundedResult, Runnable publishOwner) {
        requireObservedMetadata(dispatch, metadata, actor);
        participate(() -> {
            var row = effect(dispatch);
            Mode expectedMode = originalBoundedResult ? Mode.BOUNDED_PRESIGNED : Mode.PRESIGNED;
            if (row.ownership() != Ownership.UNADOPTED || row.identity().mode() != expectedMode
                    || !originalBoundedResult && !row.identity().presignExpiresAt().isAfter(repository.now()))
                throw new IllegalStateException("Live unadopted presigned upload required");
            recordObserved(row, metadata, actor);
            publishOwner.run();
            repository.adopt(row.identity(), actor);
        });
    }

    private static void requireObservedMetadata(Dispatch dispatch, ObjectMetadata metadata, Execution actor) {
        requireScope(dispatch.identity(), actor);
        var identity = dispatch.identity();
        if (metadata == null || !identity.objectKey().equals(metadata.objectKey()) || metadata.sizeBytes() == null
                || (identity.mode() == Mode.BOUNDED_PRESIGNED
                    ? metadata.sizeBytes() <= 0 || metadata.sizeBytes() > identity.sizeBytes()
                    : !identity.sizeBytes().equals(metadata.sizeBytes()) || !identity.contentType().equals(metadata.contentType()))
                || (identity.checksumSha256() != null && !identity.checksumSha256().equals(metadata.checksumSha256())))
            throw new IllegalArgumentException("observed object does not match original write");
    }

    private void recordObserved(StorageWriteObligation row, ObjectMetadata metadata, Execution actor) {
        if (row.observedAt() == null) repository.observed(row.identity(), metadata, actor);
        else if (!row.observedObject().equals(metadata)) throw new IllegalStateException("original observed object conflict");
    }

    /**
     * Lock order: existing active-role lock, obligation, asset/bindings. The callback only writes local
     * visibility and must retain existing owner/mutation guards. Rollback also rolls adoption back.
     */
    public void adopt(Identity identity, Execution actor, Runnable publishOwner) {
        requireScope(identity, actor);
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("adoption requires the owner's writable transaction");
        participating.executeWithoutResult(status -> {
            var row = locked(identity);
            if (row.ownership() == Ownership.ADOPTED) return;
            if (row.ownership() != Ownership.UNADOPTED || (row.observedAt() == null
                    && !(identity.mode() == Mode.DIRECT && row.returnedAt() != null)))
                throw new IllegalStateException("confirmed object and unclaimed obligation required");
            publishOwner.run();
            repository.adopt(identity, actor);
        });
    }

    /** Pending owner visibility participates in the caller transaction and shares the adoption fence. */
    public void publishPending(Identity identity, Execution actor, Runnable publishOwner) {
        requireScope(identity, actor);
        participating.executeWithoutResult(status -> {
            var row = locked(identity);
            if (row.ownership() != Ownership.UNADOPTED) throw new IllegalStateException("original reservation no longer available");
            publishOwner.run();
        });
    }

    /** Orphan-only claim. Adopted/tombstoned objects retain the existing file-deletion owner protocol. */
    public Cleanup claimCleanup(Identity identity, Long actualJobId) {
        if (actualJobId == null || actualJobId <= 0) throw new IllegalArgumentException("actual cleanup job required");
        return independent.execute(status -> {
            var row = locked(identity);
            if (row.ownership() != Ownership.UNADOPTED && row.ownership() != Ownership.CLEANUP_CLAIMED)
                throw new IllegalStateException("cleanup does not own object");
            requireDrained(row);
            cleanupGuard.requireCleanupAllowed(row);
            if (row.cleanupToken() == null) {
                repository.claimCleanup(identity, UUID.randomUUID(), actualJobId);
                row = locked(identity);
            }
            return new Cleanup(identity, row.target(), row.cleanupToken(), row.cleanupJobId(), actualJobId);
        });
    }

    /** Recheck committed owner/Hold at every retry before actual delete admission. */
    public void requireCleanupDispatch(Cleanup claim) {
        independent.executeWithoutResult(status -> checkCleanupDispatch(claim));
    }

    /** Retains the original claim while the owning authority verifies the actual current retry Job. */
    public void requireCleanupDispatchInTransaction(Cleanup claim) {
        participate(() -> checkCleanupDispatch(claim));
    }

    private void checkCleanupDispatch(Cleanup claim) {
        var row = cleanup(claim);
        if (row.ownership() != Ownership.CLEANUP_CLAIMED) throw new IllegalStateException("cleanup already completed");
        requireDrained(row);
        cleanupGuard.requireCleanupAllowed(row);
    }

    public void completeCleanup(Cleanup claim) {
        independent.executeWithoutResult(status -> {
            var row = cleanup(claim);
            if (row.ownership() != Ownership.CLEANED) repository.completeCleanup(row.identity(), claim.executionJobId());
        });
    }

    private void participate(Runnable check) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("storage admission requires the owner's writable transaction");
        participating.executeWithoutResult(status -> check.run());
    }

    private void requireDrained(StorageWriteObligation row) {
        boolean mayHaveEffect = row.identity().mode() == Mode.DIRECT ? row.wireStartedAt() != null : row.dispatchToken() != null;
        if ((mayHaveEffect && row.drainedAt() == null)
                || (row.identity().presignExpiresAt() != null && row.identity().presignExpiresAt().isAfter(repository.now())))
            throw new IllegalStateException("write may still affect original object");
    }
    private StorageWriteObligation cleanup(Cleanup claim) {
        var row = locked(claim.identity());
        if (!row.target().equals(claim.target()) || !Objects.equals(row.cleanupToken(), claim.token())
                || !Objects.equals(row.cleanupJobId(), claim.claimJobId())) throw new IllegalStateException("exact cleanup claim required");
        return row;
    }
    private StorageWriteObligation effect(Dispatch dispatch) {
        var row = dispatch(dispatch);
        if (row.identity().mode() == Mode.DIRECT && row.wireStartedAt() == null)
            throw new IllegalStateException("original DIRECT wire start required for effect facts");
        if (DIRECT_NO_WIRE.equals(row.drainEvidence()))
            throw new IllegalStateException("original DIRECT did not reach native transport");
        return row;
    }
    private StorageWriteObligation dispatch(Dispatch dispatch) {
        var row = locked(dispatch.identity());
        if (!row.target().equals(dispatch.target()) || !Objects.equals(row.dispatchToken(), dispatch.token()))
            throw new IllegalStateException("exact original dispatch required");
        return row;
    }
    private StorageWriteObligation locked(Identity identity) {
        return repository.find(identity, true).filter(row -> row.identity().equals(identity))
                .orElseThrow(() -> new IllegalStateException("exact storage obligation unavailable"));
    }
    private static void requireScope(Identity identity, Execution execution) {
        if (!identity.sourceAppId().equals(execution.sourceAppId()) || !identity.ownerTenantId().equals(execution.tenantId())) throw new IllegalArgumentException("original write owner scope required");
    }
}
