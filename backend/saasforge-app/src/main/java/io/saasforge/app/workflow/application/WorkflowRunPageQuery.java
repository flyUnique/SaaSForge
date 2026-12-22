package io.saasforge.app.workflow.application;

import io.saasforge.workflow.core.WorkflowInstanceStatus;

import java.time.Instant;

public record WorkflowRunPageQuery(
        String flowCode,
        WorkflowInstanceStatus status,
        Instant createdFrom,
        Instant createdTo,
        int pageNo,
        int pageSize
) {

    private static final int MAX_PAGE_SIZE = 100;

    public WorkflowRunPageQuery {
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

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
