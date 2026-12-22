package io.saasforge.fileparsing.application.review;

import java.util.List;
import java.util.Objects;

public record DeleteFileParseCandidateItemsResult(
        List<Long> deletedIds,
        List<Long> skippedIds,
        List<BlockedItem> blockedItems
) {

    public DeleteFileParseCandidateItemsResult {
        deletedIds = List.copyOf(Objects.requireNonNull(deletedIds, "deletedIds must not be null"));
        skippedIds = List.copyOf(Objects.requireNonNull(skippedIds, "skippedIds must not be null"));
        blockedItems = List.copyOf(Objects.requireNonNull(blockedItems, "blockedItems must not be null"));
    }

    public static DeleteFileParseCandidateItemsResult deleted(Long candidateItemId) {
        return new DeleteFileParseCandidateItemsResult(List.of(candidateItemId), List.of(), List.of());
    }

    public static DeleteFileParseCandidateItemsResult skipped(Long candidateItemId) {
        return new DeleteFileParseCandidateItemsResult(List.of(), List.of(candidateItemId), List.of());
    }

    public static DeleteFileParseCandidateItemsResult blocked(Long candidateItemId, BlockedReason reason) {
        return new DeleteFileParseCandidateItemsResult(
                List.of(),
                List.of(),
                List.of(new BlockedItem(candidateItemId, reason))
        );
    }

    public enum BlockedReason {
        NOT_FOUND,
        REQUEST_NOT_OPEN,
        VERSION_CHANGED,
        DIGEST_CHANGED,
        ALREADY_REVIEWED,
        UPDATE_CONFLICT
    }

    public record BlockedItem(
            Long candidateItemId,
            BlockedReason reason
    ) {

        public BlockedItem {
            candidateItemId = Objects.requireNonNull(candidateItemId, "candidateItemId must not be null");
            reason = Objects.requireNonNull(reason, "reason must not be null");
        }
    }
}
