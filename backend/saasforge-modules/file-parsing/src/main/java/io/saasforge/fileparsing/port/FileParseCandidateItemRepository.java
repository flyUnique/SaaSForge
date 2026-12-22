package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public interface FileParseCandidateItemRepository {

    void save(FileParseCandidateItem item);

    List<FileParseCandidateItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    /** Validates persisted candidates while retaining only the ownership and frozen binding needed for page access. */
    List<ReadBinding> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds);

    record ReadBinding(Long candidateItemId, Long tenantId, Long sourceAppId, Long requestId,
            Long profileVersionId, Long groupId) {
        public static ReadBinding from(FileParseCandidateItem item) {
            Objects.requireNonNull(item, "item must not be null");
            return new ReadBinding(item.candidateItemId(), item.tenantId(), item.sourceAppId(), item.requestId(),
                    item.profileVersionId(), item.groupId());
        }
    }

    /** Counts persisted candidate states without loading candidate content or summaries. */
    StateCounts countStatesByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    /**
     * Total includes deleted history; pending includes DRAFT, READY and FAILED.
     * Deleted candidates do not contribute to the effective review outcome.
     */
    record StateCounts(long totalCount, long pendingCount, long acceptedCount, long rejectedCount, long deletedCount) {

        public long effectiveCount() {
            return totalCount - deletedCount;
        }
    }

    Optional<FileParseCandidateItem> findById(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    );

    Optional<FileParseCandidateItem> findByIdForUpdate(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    );

    boolean compareAndSetReviewState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            FileParseCandidateItemState nextState,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            Instant updatedAt,
            Map<String, Object> safeSummary
    );

    boolean compareAndSetDeletedState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            Instant updatedAt,
            Map<String, Object> safeSummary
    );

    private static void requireReviewState(FileParseCandidateItemState state) {
        Objects.requireNonNull(state, "nextState must not be null");
        if (state != FileParseCandidateItemState.ACCEPTED && state != FileParseCandidateItemState.REJECTED) {
            throw new IllegalArgumentException("nextState must be ACCEPTED or REJECTED");
        }
    }
}
