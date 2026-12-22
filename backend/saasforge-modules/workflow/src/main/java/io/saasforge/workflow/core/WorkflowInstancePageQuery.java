package io.saasforge.workflow.core;

import java.time.Instant;
import java.util.Objects;

public record WorkflowInstancePageQuery(
        Long sourceAppId,
        Long tenantId,
        String flowCode,
        WorkflowInstanceStatus status,
        Instant createdFrom,
        Instant createdTo,
        int pageNo,
        int pageSize
) {

    private static final int MAX_PAGE_SIZE = 100;

    public WorkflowInstancePageQuery {
        sourceAppId = requirePositive(sourceAppId, "sourceAppId");
        tenantId = requirePositive(tenantId, "tenantId");
        flowCode = normalize(flowCode);
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new IllegalArgumentException("createdFrom must not be after createdTo");
        }
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("pageSize must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    private static Long requirePositive(Long value, String name) {
        Long required = Objects.requireNonNull(value, name + " must not be null");
        if (required <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return required;
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
