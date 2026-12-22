package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.security.PrincipalType;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record SubmitFileParseRequestCommand(
        Long tenantId,
        Long sourceAppId,
        String profileCode,
        int profileVersionNo,
        List<SubmitFileParseInputItemCommand> inputItems,
        String bizType,
        String bizId,
        String idempotencyKey,
        PrincipalType requestedByType,
        Long requestedById,
        int priority
) {

    public SubmitFileParseRequestCommand {
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        profileCode = requireText(profileCode, "profileCode");
        if (profileVersionNo < 1) {
            throw new IllegalArgumentException("profileVersionNo must be positive");
        }
        inputItems = requireInputItems(inputItems);
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        requestedByType = Objects.requireNonNull(requestedByType, "requestedByType must not be null");
        requestedById = requireId(requestedById, "requestedById");
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
    }

    public String inputFileCode() {
        return primaryInput().fileCode();
    }

    public String inputDigest() {
        return primaryInput().checksumSha256();
    }

    public FileParseSubmissionMode submissionMode() {
        return inputItems.size() == 1 ? FileParseSubmissionMode.SINGLE_FILE : FileParseSubmissionMode.MULTI_FILE;
    }

    private SubmitFileParseInputItemCommand primaryInput() {
        return inputItems.get(0);
    }

    private static Long requireId(Long value, String fieldName) {
        Long id = Objects.requireNonNull(value, fieldName + " must not be null");
        if (id < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return id;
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

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
