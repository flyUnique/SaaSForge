package io.saasforge.file.port;

import io.saasforge.file.application.TemporaryFileBindingCandidate;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface FileRepository {
    default boolean isObjectDeletionCompleted(Long tenantId, Long sourceAppId, Long fileId) { return false; }


    /** Serializes exact role completion within the caller's short transaction, before any asset row lock. */
    void lockActiveRole(Long tenantId, Long sourceAppId, String bizType, String bizId, String bizRole);

    void saveAsset(FileAsset asset);

    /** Atomically persist a deleted asset and delegate physical cleanup to File for this trusted App.
     * Caller-owned discard protocols keep using saveAsset and retain their own cleanup authorization.
     */
    void saveAssetForObjectDeletion(FileAsset asset, Long sourceAppId);

    void saveBinding(FileBinding binding);

    Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode);

    Optional<FileAsset> findAssetById(Long tenantId, Long fileId);

    /** Restricted lifecycle lookup: includes logically deleted uploads for authorized cleanup retries. */
    Optional<FileAsset> findUploadForDiscard(Long tenantId, String fileCode);

    /** Includes an unbound reference solely to reauthorize the original upload's cleanup. */
    Optional<FileBinding> findUploadBindingForDiscard(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId);

    Optional<FileAsset> findAssetByIdempotencyKey(
            Long tenantId,
            FileActorType createdByType,
            Long createdById,
            String idempotencyKey
    );

    List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId);

    List<FileBinding> findActiveBindingsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId);
    /** Exact App/native object/role/code lookup; file storage tenant is discovered and then authorized, never guessed. */
    List<FileBinding> findOwnedMetadataBindings(Long sourceAppId, String fileCode, String bizType, String bizId, String bizRole);
    /** Exact App and file identity, including the fixed business role; returns at most two matches. */
    List<FileBinding> findOwnedMetadataBindingsByFileId(Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole);

    List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId);

    List<FileBinding> findActiveBindingsByBizTypeBefore(
            Long tenantId, Long sourceAppId,
            String bizType,
            Instant cutoff,
            Long afterBindingId,
            int limit
    );

    List<FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, Set<Long> bindingIds);

    List<TemporaryFileBindingCandidate> findExpiredActiveBindings(
            Long tenantId, Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            Instant cursorBoundAt,
            Long cursorBindingId,
            int limit
    );

    Optional<FileBinding> findBindingByIdForUpdate(Long tenantId, Long sourceAppId, Long bindingId);

    Optional<FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId);

    Optional<FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole);

    default boolean hasActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
        return findActiveBinding(tenantId, sourceAppId, fileId, bizType, bizId, bizRole).isPresent();
    }

    default List<FileBinding> findActiveBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
        return findBindingsByFileId(tenantId, sourceAppId, fileId).stream()
                .filter(binding -> binding.unboundAt() == null)
                .toList();
    }
    /** Internal lifecycle inspection of all Apps sharing a tenant-owned storage object. */
    /** Physical cleanup rechecks historical references across their actual Apps; grants no user access. */
    default List<FileBinding> findAllBindingsByFileIdForCleanup(Long tenantId, Long fileId) {
        throw new UnsupportedOperationException("Exact cleanup reference history is required");
    }

    List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId);
}
