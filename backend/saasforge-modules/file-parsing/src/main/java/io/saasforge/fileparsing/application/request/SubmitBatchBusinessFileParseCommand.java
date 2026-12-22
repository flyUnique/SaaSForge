package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.security.SecurityContext;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record SubmitBatchBusinessFileParseCommand(
        SecurityContext context,
        String profileCode,
        List<SubmitFileParseInputItemCommand> inputItems,
        FileParseBusinessReference businessReference,
        String batchIdempotencyKey,
        int priority,
        FileParseBatchRequestGroupingMode groupingMode
) {

    public SubmitBatchBusinessFileParseCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        profileCode = requireText(profileCode, "profileCode must not be blank");
        inputItems = requireInputItems(inputItems);
        businessReference = Objects.requireNonNull(businessReference, "businessReference must not be null");
        batchIdempotencyKey = requireText(batchIdempotencyKey, "batchIdempotencyKey must not be blank");
        groupingMode = Objects.requireNonNull(groupingMode, "groupingMode must not be null");
        if (context.sessionId() == null) {
            throw new IllegalArgumentException("context sessionId must not be null");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
    }

    public SubmitBatchBusinessFileParseCommand(
            SecurityContext context,
            String profileCode,
            List<SubmitFileParseInputItemCommand> inputItems,
            FileParseBusinessReference businessReference,
            String batchIdempotencyKey,
            int priority
    ) {
        this(
                context,
                profileCode,
                inputItems,
                businessReference,
                batchIdempotencyKey,
                priority,
                FileParseBatchRequestGroupingMode.PER_ITEM
        );
    }

    private static List<SubmitFileParseInputItemCommand> requireInputItems(
            List<SubmitFileParseInputItemCommand> items
    ) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("inputItems must not be empty");
        }
        List<SubmitFileParseInputItemCommand> copied = items.stream()
                .map(item -> Objects.requireNonNull(item, "inputItems must not contain null"))
                .sorted(Comparator.comparingInt(SubmitFileParseInputItemCommand::itemOrder))
                .toList();
        int expectedOrder = 0;
        for (SubmitFileParseInputItemCommand item : copied) {
            if (item.itemOrder() != expectedOrder) {
                throw new IllegalArgumentException("inputItems itemOrder must be contiguous from zero");
            }
            expectedOrder++;
        }
        return List.copyOf(copied);
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
