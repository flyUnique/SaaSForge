package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.review.DeleteFileParseCandidateItemCommand;

import java.util.List;
import java.util.Objects;

public record BulkDeleteFileParseCandidateItemsRequest(
        List<Item> items
) {

    public BulkDeleteFileParseCandidateItemsRequest {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("items must not be empty");
        }
        items = List.copyOf(items);
    }

    List<DeleteFileParseCandidateItemCommand> toCommands(Long requestId) {
        return items.stream()
                .map(item -> item.toCommand(requestId))
                .toList();
    }

    public record Item(
            Long candidateItemId,
            Long candidateItemVersionNo,
            String candidateDigest
    ) {

        public Item {
            candidateItemId = Objects.requireNonNull(candidateItemId, "candidateItemId must not be null");
            candidateItemVersionNo = Objects.requireNonNull(
                    candidateItemVersionNo,
                    "candidateItemVersionNo must not be null"
            );
            if (candidateItemVersionNo < 0) {
                throw new IllegalArgumentException("candidateItemVersionNo must not be negative");
            }
            candidateDigest = requireText(candidateDigest, "candidateDigest");
        }

        DeleteFileParseCandidateItemCommand toCommand(Long requestId) {
            return new DeleteFileParseCandidateItemCommand(
                    requestId,
                    candidateItemId,
                    candidateItemVersionNo,
                    candidateDigest
            );
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
