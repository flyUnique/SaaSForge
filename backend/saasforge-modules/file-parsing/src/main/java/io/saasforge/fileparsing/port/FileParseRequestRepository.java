package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileParseRequestRepository {

    List<FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            FileParseBusinessReadScope scope, List<Long> requestIds
    );

    void save(FileParseRequestSnapshot request);

    Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId);

    Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId);

    Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId);

    Optional<FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId);

    /** Exact scoped request lock without waiting behind a lifecycle transaction. */
    default Optional<FileParseRequestSnapshot> tryFindSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.empty();
    }

    boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId);

    boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            Instant now
    );

    Optional<FileParseRequest> findByIdempotencyKey(Long tenantId, Long sourceAppId, String profileCode, String idempotencyKey);

    Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String idempotencyKey
    );

    boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            Instant now
    );

    boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            Instant now
    );

    boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            Instant now
    );

    boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            Instant now
    );

    long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope
    );

    long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope
    );

    long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    );

    long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    );

    List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            int offset,
            int limit
    );

    List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            int offset,
            int limit
    );

    List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses,
            int offset,
            int limit
    );

    List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses,
            int offset,
            int limit
    );

    private static void requireActiveCheckpoint(FileParseRequestStatus status, Long activeCheckpointId) {
        if (status == FileParseRequestStatus.WAITING_CONFIRMATION) {
            if (activeCheckpointId == null || activeCheckpointId < 1) {
                throw new IllegalArgumentException("activeCheckpointId must be positive while waiting confirmation");
            }
        } else if (activeCheckpointId != null) {
            throw new IllegalArgumentException("activeCheckpointId must be null outside waiting confirmation");
        }
    }

    private static void requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }
}
