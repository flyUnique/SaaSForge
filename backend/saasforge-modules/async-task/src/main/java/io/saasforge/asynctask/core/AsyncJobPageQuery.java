package io.saasforge.asynctask.core;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AsyncJobPageQuery(
        Long tenantId,
        Long sourceAppId,
        Set<String> excludedJobTypes,
        String jobType,
        String bizType,
        String bizId,
        AsyncJobStatus status,
        PrincipalType requestedByType,
        Long requestedById,
        Instant createdFrom,
        Instant createdTo,
        int pageNo,
        int pageSize
) {

    public AsyncJobPageQuery {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        excludedJobTypes = Set.copyOf(Objects.requireNonNull(
                excludedJobTypes, "excludedJobTypes must not be null"));
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }

    public AsyncJobPageQuery(
            Long tenantId,
            String jobType,
            String bizType,
            String bizId,
            AsyncJobStatus status,
            PrincipalType requestedByType,
            Long requestedById,
            Instant createdFrom,
            Instant createdTo,
            int pageNo,
            int pageSize
    ) {
        this(tenantId, null, Set.of(), jobType, bizType, bizId, status, requestedByType,
                requestedById, createdFrom, createdTo, pageNo, pageSize);
    }
}
