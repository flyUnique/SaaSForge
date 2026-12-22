package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService.Snapshot;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatchStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;

import java.util.List;
import java.util.Objects;

public record SubmitBatchFileParseRequestResult(
        Long batchId,
        FileParseSubmissionBatchStatus status,
        int expectedItemCount,
        int acceptedItemCount,
        int failedItemCount,
        boolean reusedExisting,
        List<SubmittedFileParseRequestItemResult> items
) {
    public SubmitBatchFileParseRequestResult {
        batchId = requireId(batchId, "batchId");
        status = Objects.requireNonNull(status, "status must not be null");
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
    }

    public static SubmitBatchFileParseRequestResult from(Snapshot snapshot, boolean reusedExisting) {
        return new SubmitBatchFileParseRequestResult(
                snapshot.batch().id(), snapshot.batch().status(), snapshot.batch().expectedItemCount(),
                snapshot.batch().acceptedItemCount(), snapshot.batch().failedItemCount(), reusedExisting,
                snapshot.items().stream().map(SubmittedFileParseRequestItemResult::from).toList()
        );
    }

    public record SubmittedFileParseRequestItemResult(
            Long submissionItemId,
            int itemOrder,
            String fileCode,
            String clientFileId,
            String sourceClientFileId,
            String safeFilename,
            String memberPathDigest,
            String requestGroupKey,
            Long requestId,
            Long asyncJobId,
            FileParseSubmissionItemStatus status,
            String errorCode,
            String errorSummary,
            int attemptNo
    ) {
        static SubmittedFileParseRequestItemResult from(FileParseSubmissionItem item) {
            return new SubmittedFileParseRequestItemResult(
                    item.id(), item.itemOrder(), item.fileCode(), item.clientFileId(), item.sourceClientFileId(),
                    item.safeFilename(),
                    item.memberPathDigest(), item.requestGroupKey(), item.requestId(), item.asyncJobId(), item.status(),
                    item.errorCode(), item.errorSummary(), item.attemptNo()
            );
        }
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
}
