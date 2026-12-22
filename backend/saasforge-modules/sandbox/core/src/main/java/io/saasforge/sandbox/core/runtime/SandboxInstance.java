package io.saasforge.sandbox.core.runtime;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SandboxInstance {

    private static final Set<SandboxInstanceStatus> TERMINAL_STATUSES = Set.of(
            SandboxInstanceStatus.TERMINATED,
            SandboxInstanceStatus.EXPIRED,
            SandboxInstanceStatus.FAILED
    );

    private static final Map<SandboxInstanceStatus, Set<SandboxInstanceStatus>> ALLOWED_TRANSITIONS = Map.of(
            SandboxInstanceStatus.REQUESTED, Set.of(
                    SandboxInstanceStatus.PROVISIONING,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.PROVISIONING, Set.of(
                    SandboxInstanceStatus.RUNNING,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.RUNNING, Set.of(
                    SandboxInstanceStatus.PAUSING,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.EXPIRED,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.PAUSING, Set.of(
                    SandboxInstanceStatus.PAUSED,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.PAUSED, Set.of(
                    SandboxInstanceStatus.RESUMING,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.EXPIRED,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.RESUMING, Set.of(
                    SandboxInstanceStatus.RUNNING,
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.ROTATING, Set.of(
                    SandboxInstanceStatus.TERMINATING,
                    SandboxInstanceStatus.FAILED
            ),
            SandboxInstanceStatus.TERMINATING, Set.of(
                    SandboxInstanceStatus.TERMINATED,
                    SandboxInstanceStatus.FAILED
            )
    );

    private final Long id;
    private final SandboxRuntimeScope scope;
    private final String ownerType;
    private final String ownerRef;
    private final String templateCode;
    private final Integer templateVersion;
    private final String templateDigest;
    private final String profileCode;
    private final Integer profileVersion;
    private final String profileDigest;
    private final String providerCode;
    private final String protocolVersion;
    private final String providerRouteDigest;
    private final String providerRouteSnapshot;
    private String providerBindingFormat;
    private String providerBindingPayload;
    private String providerBindingDigest;
    private Instant providerBindingPreparedAt;
    private String providerScopeTag;
    private String providerInstanceReference;
    private String providerInstanceReferenceDigest;
    private String providerSessionFormat;
    private String providerSessionDigest;
    private String providerSessionPayload;
    private long providerSessionVersion;
    private Long providerSessionFencingToken;
    private Instant providerSessionExpiresAt;
    private SandboxInstanceStatus status;
    private SandboxInstanceStatus rotationReturnStatus;
    private long fencingToken;
    private long versionNo;
    private Instant expiresAt;
    private final Instant createdAt;
    private Instant updatedAt;

    private SandboxInstance(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            SandboxInstanceStatus status,
            Instant expiresAt,
            Instant now
    ) {
        this.id = requirePositive(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.ownerType = requireText(ownerType, "ownerType");
        this.ownerRef = requireText(ownerRef, "ownerRef");
        this.templateCode = requireText(templateCode, "templateCode");
        this.templateVersion = requirePositive(templateVersion, "templateVersion");
        this.templateDigest = requireDigest(templateDigest, "templateDigest");
        this.profileCode = requireText(profileCode, "profileCode");
        this.profileVersion = requirePositive(profileVersion, "profileVersion");
        this.profileDigest = requireDigest(profileDigest, "profileDigest");
        this.providerCode = requireText(providerCode, "providerCode");
        this.protocolVersion = requireText(protocolVersion, "protocolVersion");
        this.providerRouteDigest = requireDigest(providerRouteDigest, "providerRouteDigest");
        this.providerRouteSnapshot = requireText(providerRouteSnapshot, "providerRouteSnapshot");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
        this.fencingToken = 0L;
        this.versionNo = 0L;
        this.providerSessionVersion = 0L;
    }

    public static SandboxInstance requested(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            Instant expiresAt,
            Instant now
    ) {
        return new SandboxInstance(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                SandboxInstanceStatus.REQUESTED,
                expiresAt,
                now
        );
    }

    public static SandboxInstance requested(
            Long id,
            SandboxRuntimeScope scope,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            Instant expiresAt,
            Instant now
    ) {
        return requested(
                id,
                scope,
                "SANDBOX",
                id.toString(),
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                "{}",
                expiresAt,
                now
        );
    }

    public static SandboxInstance requested(
            Long id,
            SandboxRuntimeScope scope,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            Instant now
    ) {
        Instant createdAt = Objects.requireNonNull(now, "now must not be null");
        return requested(
                id,
                scope,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                createdAt.plusSeconds(3600),
                createdAt
        );
    }

    public static SandboxInstance provisioning(
            SandboxRuntimeScope scope,
            Long id,
            SandboxPreparedProviderBinding binding,
            Instant now
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        SandboxPreparedProviderBinding fixedBinding = Objects.requireNonNull(binding, "binding must not be null");
        SandboxInstance instance = new SandboxInstance(
                id,
                scope,
                "SANDBOX",
                id.toString(),
                "prepared-template",
                1,
                fixedBinding.digest(),
                "prepared-profile",
                1,
                fixedBinding.digest(),
                fixedBinding.providerCode(),
                fixedBinding.protocolVersion(),
                fixedBinding.digest(),
                "{}",
                SandboxInstanceStatus.PROVISIONING,
                now.plusSeconds(3600),
                now
        );
        instance.fencingToken = 1L;
        return instance;
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerBindingDigest,
            SandboxInstanceStatus status,
            long fencingToken,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                "SANDBOX",
                id.toString(),
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                "{}",
                null,
                null,
                providerBindingDigest,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0L,
                status,
                fencingToken,
                expiresAt,
                createdAt,
                updatedAt
        );
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            SandboxInstanceStatus status,
            long fencingToken,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest,
                providerBindingPreparedAt,
                providerScopeTag,
                providerInstanceReference,
                providerInstanceReferenceDigest,
                providerSessionFormat,
                providerSessionDigest,
                providerSessionPayload,
                providerSessionVersion,
                inferProviderSessionFencingToken(
                        providerSessionFormat,
                        providerSessionDigest,
                        providerSessionPayload,
                        fencingToken
                ),
                status,
                fencingToken,
                0L,
                expiresAt,
                createdAt,
                updatedAt
        );
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            SandboxInstanceStatus status,
            long fencingToken,
            long versionNo,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest,
                providerBindingPreparedAt,
                providerScopeTag,
                providerInstanceReference,
                providerInstanceReferenceDigest,
                providerSessionFormat,
                providerSessionDigest,
                providerSessionPayload,
                providerSessionVersion,
                inferProviderSessionFencingToken(
                        providerSessionFormat,
                        providerSessionDigest,
                        providerSessionPayload,
                        fencingToken
                ),
                status,
                fencingToken,
                versionNo,
                expiresAt,
                createdAt,
                updatedAt
        );
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            Long providerSessionFencingToken,
            SandboxInstanceStatus status,
            long fencingToken,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest,
                providerBindingPreparedAt,
                providerScopeTag,
                providerInstanceReference,
                providerInstanceReferenceDigest,
                providerSessionFormat,
                providerSessionDigest,
                providerSessionPayload,
                providerSessionVersion,
                providerSessionFencingToken,
                status,
                fencingToken,
                0L,
                expiresAt,
                createdAt,
                updatedAt
        );
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            Long providerSessionFencingToken,
            SandboxInstanceStatus status,
            long fencingToken,
            long versionNo,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        if (status == SandboxInstanceStatus.ROTATING) {
            throw new IllegalArgumentException("rotationReturnStatus is required for ROTATING status");
        }
        SandboxInstance instance = new SandboxInstance(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                Objects.requireNonNull(status, "status must not be null"),
                Objects.requireNonNull(expiresAt, "expiresAt must not be null"),
                Objects.requireNonNull(createdAt, "createdAt must not be null")
        );
        instance.setProtectedProviderBindingFields(
                providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest,
                providerBindingPreparedAt,
                providerScopeTag
        );
        instance.providerInstanceReference = providerInstanceReference;
        if (providerInstanceReferenceDigest != null) {
            instance.providerInstanceReferenceDigest = requireDigest(
                    providerInstanceReferenceDigest,
                    "providerInstanceReferenceDigest"
            );
        }
        instance.setProtectedProviderSessionFields(
                providerSessionFormat,
                providerSessionDigest,
                providerSessionPayload
        );
        if (providerSessionVersion < 0) {
            throw new IllegalArgumentException("providerSessionVersion must be non-negative");
        }
        instance.providerSessionVersion = providerSessionVersion;
        instance.providerSessionFencingToken = validateProviderSessionFencingToken(
                providerSessionFencingToken,
                instance.hasProtectedProviderSessionFields()
        );
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
        instance.fencingToken = fencingToken;
        instance.versionNo = requireNonNegative(versionNo, "versionNo");
        instance.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        return instance;
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            Long providerSessionFencingToken,
            SandboxInstanceStatus status,
            SandboxInstanceStatus rotationReturnStatus,
            long fencingToken,
            long versionNo,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        SandboxInstanceStatus requiredStatus = Objects.requireNonNull(status, "status must not be null");
        if (requiredStatus == SandboxInstanceStatus.ROTATING) {
            if (rotationReturnStatus != SandboxInstanceStatus.RUNNING
                    && rotationReturnStatus != SandboxInstanceStatus.PAUSED) {
                throw new IllegalArgumentException("ROTATING status requires RUNNING or PAUSED rotationReturnStatus");
            }
        } else if (rotationReturnStatus != null) {
            throw new IllegalArgumentException("rotationReturnStatus requires ROTATING status");
        }
        SandboxInstance instance = reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                templateCode,
                templateVersion,
                templateDigest,
                profileCode,
                profileVersion,
                profileDigest,
                providerCode,
                protocolVersion,
                providerRouteDigest,
                providerRouteSnapshot,
                providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest,
                providerBindingPreparedAt,
                providerScopeTag,
                providerInstanceReference,
                providerInstanceReferenceDigest,
                providerSessionFormat,
                providerSessionDigest,
                providerSessionPayload,
                providerSessionVersion,
                providerSessionFencingToken,
                requiredStatus == SandboxInstanceStatus.ROTATING ? rotationReturnStatus : requiredStatus,
                fencingToken,
                versionNo,
                expiresAt,
                createdAt,
                updatedAt
        );
        instance.status = requiredStatus;
        instance.rotationReturnStatus = rotationReturnStatus;
        return instance;
    }

    public static SandboxInstance reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            String ownerType,
            String ownerRef,
            String templateCode,
            Integer templateVersion,
            String templateDigest,
            String profileCode,
            Integer profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            String providerRouteSnapshot,
            String providerBindingFormat,
            String providerBindingPayload,
            String providerBindingDigest,
            Instant providerBindingPreparedAt,
            String providerScopeTag,
            String providerInstanceReference,
            String providerInstanceReferenceDigest,
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long providerSessionVersion,
            Long providerSessionFencingToken,
            SandboxInstanceStatus status,
            SandboxInstanceStatus rotationReturnStatus,
            long fencingToken,
            long versionNo,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt,
            Instant providerSessionExpiresAt
    ) {
        SandboxInstance instance = reconstitute(
                id, scope, ownerType, ownerRef, templateCode, templateVersion, templateDigest,
                profileCode, profileVersion, profileDigest, providerCode, protocolVersion,
                providerRouteDigest, providerRouteSnapshot, providerBindingFormat,
                providerBindingPayload,
                providerBindingDigest, providerBindingPreparedAt, providerScopeTag,
                providerInstanceReference, providerInstanceReferenceDigest, providerSessionFormat,
                providerSessionDigest, providerSessionPayload, providerSessionVersion, providerSessionFencingToken,
                status, rotationReturnStatus, fencingToken, versionNo, expiresAt, createdAt, updatedAt);
        if (providerSessionExpiresAt != null && !instance.hasProtectedProviderSession()) {
            throw new IllegalArgumentException("providerSessionExpiresAt requires provider session material");
        }
        instance.providerSessionExpiresAt = providerSessionExpiresAt;
        return instance;
    }

    public void transitionTo(SandboxInstanceStatus next, Instant now, long expectedFence) {
        Objects.requireNonNull(next, "next must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (TERMINAL_STATUSES.contains(status)) {
            throw new IllegalStateException("terminal sandbox instance cannot transition");
        }
        if (!ALLOWED_TRANSITIONS.getOrDefault(status, Set.of()).contains(next)) {
            throw new IllegalStateException("invalid sandbox instance transition: " + status + " -> " + next);
        }
        if (status == SandboxInstanceStatus.ROTATING) {
            rotationReturnStatus = null;
        }
        status = next;
        updatedAt = now;
        fencingToken++;
    }

    public void beginSessionRotation(Instant now, long expectedFence) {
        Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (status != SandboxInstanceStatus.RUNNING && status != SandboxInstanceStatus.PAUSED) {
            throw new IllegalStateException("sandbox session rotation requires RUNNING or PAUSED status");
        }
        rotationReturnStatus = status;
        status = SandboxInstanceStatus.ROTATING;
        updatedAt = now;
        fencingToken++;
    }

    /** Only a definitive provider refusal may undo an in-progress lifecycle request. */
    public boolean rejectLifecycleOperation(SandboxOperationType operationType, Instant now, long expectedFence) {
        Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (operationType == SandboxOperationType.SANDBOX_KILL && status == SandboxInstanceStatus.TERMINATING) {
            // Retain termination intent, but advance its revision so a definitive refusal can be retried.
            updatedAt = now;
            fencingToken++;
            return true;
        }
        if (operationType == SandboxOperationType.SANDBOX_RENEW && status == SandboxInstanceStatus.ROTATING) {
            abortSessionRotation(now, expectedFence);
            return true;
        }
        SandboxInstanceStatus restored = switch (operationType) {
            case SANDBOX_CREATE -> status == SandboxInstanceStatus.REQUESTED || status == SandboxInstanceStatus.PROVISIONING
                    ? SandboxInstanceStatus.FAILED : null;
            case SANDBOX_PAUSE -> status == SandboxInstanceStatus.PAUSING ? SandboxInstanceStatus.RUNNING : null;
            case SANDBOX_RESUME -> status == SandboxInstanceStatus.RESUMING ? SandboxInstanceStatus.PAUSED : null;
            default -> null;
        };
        if (restored == null) {
            return false;
        }
        status = restored;
        updatedAt = now;
        fencingToken++;
        return true;
    }

    public void completeSessionRotation(Instant now, long expectedFence) {
        finishSessionRotation(now, expectedFence);
    }

    public void abortSessionRotation(Instant now, long expectedFence) {
        finishSessionRotation(now, expectedFence);
    }

    public void requireOperationAllowed(SandboxOperationType operationType, boolean reconciliation) {
        SandboxOperationType requiredType = Objects.requireNonNull(
                operationType,
                "operationType must not be null"
        );
        if ((requiredType == SandboxOperationType.PORT_REQUEST || requiredType == SandboxOperationType.PORT_RESOLVE)
                && status != SandboxInstanceStatus.RUNNING) {
            throw new SandboxLeaseLostException("sandbox port access requires RUNNING status");
        }
        if (status != SandboxInstanceStatus.ROTATING
                || reconciliation
                || requiredType == SandboxOperationType.SANDBOX_INSPECT
                || requiredType == SandboxOperationType.SANDBOX_KILL) {
            return;
        }
        throw new SandboxLeaseLostException("sandbox operation is blocked during session rotation");
    }

    public void fixProviderBindingDigest(String digest, long expectedFence) {
        requireCurrentFence(expectedFence);
        String fixedDigest = requireDigest(digest, "providerBindingDigest");
        if (providerBindingDigest != null && !providerBindingDigest.equals(fixedDigest)) {
            throw new IllegalStateException("provider binding digest is immutable");
        }
        providerBindingDigest = fixedDigest;
        fencingToken++;
    }

    public void protectProviderBinding(
            String format,
            String ciphertext,
            String digest,
            Instant preparedAt,
            String scopeTag,
            long expectedFence
    ) {
        requireCurrentFence(expectedFence);
        if (hasProtectedProviderBinding()) {
            if (!Objects.equals(providerBindingDigest, digest)) {
                throw new IllegalStateException("provider binding digest is immutable");
            }
            return;
        }
        setProtectedProviderBindingFields(format, ciphertext, digest, preparedAt, scopeTag);
        updatedAt = Objects.requireNonNull(preparedAt, "preparedAt must not be null");
    }

    public void acceptProviderInstanceReference(String reference, long expectedFence, Instant now) {
        requireCurrentFence(expectedFence);
        providerInstanceReference = requireText(reference, "providerInstanceReference");
        providerInstanceReferenceDigest = sha256(reference);
        updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void replaceProtectedProviderSession(
            String format,
            String ciphertext,
            String digest,
            long expectedFence,
            Instant now
    ) {
        requireCurrentFence(expectedFence);
        String nextDigest = requireDigest(digest, "providerSessionDigest");
        if (hasProtectedProviderSession() && Objects.equals(providerSessionDigest, nextDigest)) {
            updatedAt = Objects.requireNonNull(now, "now must not be null");
            return;
        }
        setProtectedProviderSessionFields(format, nextDigest, ciphertext);
        providerSessionVersion++;
        providerSessionFencingToken = expectedFence;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void clearProtectedProviderSession(long expectedFence, Instant now) {
        requireCurrentFence(expectedFence);
        if (hasProtectedProviderSession()) {
            providerSessionVersion++;
        }
        providerSessionFormat = null;
        providerSessionDigest = null;
        providerSessionPayload = null;
        providerSessionFencingToken = null;
        providerSessionExpiresAt = null;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public boolean recordProviderSessionExpiresAt(Instant nextExpiresAt, long expectedFence, Instant now) {
        Instant requiredExpiresAt = Objects.requireNonNull(nextExpiresAt, "nextExpiresAt must not be null");
        Instant requiredNow = Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (!requiredExpiresAt.isAfter(requiredNow)) {
            throw new IllegalArgumentException("provider session expiry must be in the future");
        }
        if (requiredExpiresAt.equals(providerSessionExpiresAt)) {
            return false;
        }
        providerSessionExpiresAt = requiredExpiresAt;
        updatedAt = requiredNow;
        return true;
    }

    public boolean extendExpiresAt(Instant nextExpiresAt, long expectedFence, Instant now) {
        Objects.requireNonNull(nextExpiresAt, "nextExpiresAt must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (!nextExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException("nextExpiresAt must be in the future");
        }
        if (!nextExpiresAt.isAfter(expiresAt)) {
            return false;
        }
        expiresAt = nextExpiresAt;
        updatedAt = now;
        fencingToken++;
        return true;
    }

    public boolean acceptsProviderReference(String reference) {
        return providerInstanceReference != null && providerInstanceReference.equals(reference);
    }

    public boolean hasProtectedProviderBinding() {
        return providerBindingFormat != null
                && providerBindingPayload != null
                && providerBindingDigest != null
                && providerBindingPreparedAt != null
                && providerScopeTag != null;
    }

    public boolean hasProtectedProviderSession() {
        return hasProtectedProviderSessionFields()
                && providerSessionFencingToken != null;
    }

    public Long id() {
        return id;
    }

    public SandboxRuntimeScope scope() {
        return scope;
    }

    public String ownerType() {
        return ownerType;
    }

    public String ownerRef() {
        return ownerRef;
    }

    public String templateCode() {
        return templateCode;
    }

    public Integer templateVersion() {
        return templateVersion;
    }

    public String templateDigest() {
        return templateDigest;
    }

    public String profileCode() {
        return profileCode;
    }

    public Integer profileVersion() {
        return profileVersion;
    }

    public String profileDigest() {
        return profileDigest;
    }

    public String providerCode() {
        return providerCode;
    }

    public String protocolVersion() {
        return protocolVersion;
    }

    public String providerRouteDigest() {
        return providerRouteDigest;
    }

    public String providerRouteSnapshot() {
        return providerRouteSnapshot;
    }

    public Optional<String> providerBindingFormat() {
        return Optional.ofNullable(providerBindingFormat);
    }

    public Optional<String> providerBindingPayload() {
        return Optional.ofNullable(providerBindingPayload);
    }

    public String providerBindingDigest() {
        return providerBindingDigest;
    }

    public Optional<Instant> providerBindingPreparedAt() {
        return Optional.ofNullable(providerBindingPreparedAt);
    }

    public Optional<String> providerScopeTag() {
        return Optional.ofNullable(providerScopeTag);
    }

    public Optional<SandboxProviderInstanceReference> providerInstanceReference() {
        return Optional.ofNullable(providerInstanceReference).map(SandboxProviderInstanceReference::new);
    }

    public Optional<String> providerInstanceReferenceDigest() {
        return Optional.ofNullable(providerInstanceReferenceDigest);
    }

    public Optional<String> providerSessionFormat() {
        return Optional.ofNullable(providerSessionFormat);
    }

    public Optional<String> providerSessionDigest() {
        return Optional.ofNullable(providerSessionDigest);
    }

    public Optional<String> providerSessionPayload() {
        return Optional.ofNullable(providerSessionPayload);
    }

    public long providerSessionVersion() {
        return providerSessionVersion;
    }

    public Optional<Long> providerSessionFencingToken() {
        return Optional.ofNullable(providerSessionFencingToken);
    }

    public Optional<Instant> providerSessionExpiresAt() {
        return Optional.ofNullable(providerSessionExpiresAt);
    }

    public SandboxInstanceStatus status() {
        return status;
    }

    public Optional<SandboxInstanceStatus> rotationReturnStatus() {
        return Optional.ofNullable(rotationReturnStatus);
    }

    public long fencingToken() {
        return fencingToken;
    }

    public long versionNo() {
        return versionNo;
    }

    public void assignVersionNo(long nextVersionNo) {
        versionNo = requireNonNegative(nextVersionNo, "versionNo");
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    private void finishSessionRotation(Instant now, long expectedFence) {
        Objects.requireNonNull(now, "now must not be null");
        requireCurrentFence(expectedFence);
        if (status != SandboxInstanceStatus.ROTATING || rotationReturnStatus == null) {
            throw new IllegalStateException("sandbox session rotation is not active");
        }
        status = rotationReturnStatus;
        rotationReturnStatus = null;
        updatedAt = now;
        fencingToken++;
    }

    private void setProtectedProviderBindingFields(
            String format,
            String ciphertext,
            String digest,
            Instant preparedAt,
            String scopeTag
    ) {
        if (format == null && ciphertext == null && digest == null && preparedAt == null && scopeTag == null) {
            return;
        }
        providerBindingFormat = requireText(format, "providerBindingFormat");
        providerBindingPayload = requireText(ciphertext, "providerBindingPayload");
        providerBindingDigest = requireDigest(digest, "providerBindingDigest");
        providerBindingPreparedAt = Objects.requireNonNull(preparedAt, "providerBindingPreparedAt must not be null");
        providerScopeTag = requireText(scopeTag, "providerScopeTag");
    }

    private void setProtectedProviderSessionFields(
            String format,
            String digest,
            String ciphertext
    ) {
        if (format == null && digest == null && ciphertext == null) {
            return;
        }
        providerSessionFormat = requireText(format, "providerSessionFormat");
        providerSessionDigest = requireDigest(digest, "providerSessionDigest");
        providerSessionPayload = requireText(ciphertext, "providerSessionPayload");
    }

    private boolean hasProtectedProviderSessionFields() {
        return providerSessionFormat != null
                && providerSessionDigest != null
                && providerSessionPayload != null;
    }

    private static Long inferProviderSessionFencingToken(
            String providerSessionFormat,
            String providerSessionDigest,
            String providerSessionPayload,
            long fencingToken
    ) {
        if (providerSessionFormat == null
                && providerSessionDigest == null
                && providerSessionPayload == null) {
            return null;
        }
        return fencingToken;
    }

    private static Long validateProviderSessionFencingToken(Long value, boolean hasProtectedProviderSession) {
        if (!hasProtectedProviderSession) {
            if (value != null) {
                throw new IllegalArgumentException("providerSessionFencingToken requires provider session fields");
            }
            return null;
        }
        if (value == null || value < 0) {
            throw new IllegalArgumentException("providerSessionFencingToken must be non-negative");
        }
        return value;
    }

    private void requireCurrentFence(long expectedFence) {
        if (fencingToken != expectedFence) {
            throw new SandboxLeaseLostException("stale sandbox instance fence");
        }
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static Integer requirePositive(Integer value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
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
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }

    private static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }

    private static String sha256(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }
}
