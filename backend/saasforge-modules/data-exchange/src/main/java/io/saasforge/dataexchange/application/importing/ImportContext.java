package io.saasforge.dataexchange.application.importing;

import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;

import java.util.Map;
import java.util.Objects;

public record ImportContext(
        Long tenantId,
        Long sourceAppId,
        Long jobId,
        Long templateVersionId,
        String handlerCode,
        ImportCommitMode commitMode,
        ImportExecutionMode executionMode,
        Map<String, Object> attributes
) {

    public ImportContext {
        requirePositive(tenantId, "tenantId");
        requirePositive(sourceAppId, "sourceAppId");
        requirePositive(jobId, "jobId");
        requirePositive(templateVersionId, "templateVersionId");
        if (handlerCode == null || handlerCode.isBlank()) {
            throw new IllegalArgumentException("handlerCode must not be blank");
        }
        Objects.requireNonNull(commitMode, "commitMode must not be null");
        Objects.requireNonNull(executionMode, "executionMode must not be null");
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
