package io.saasforge.iam.adapter.retention;

import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionTenantProvider;

import java.util.List;
import java.util.Objects;

public final class IamRetentionTenantProvider implements RetentionTenantProvider {

    private static final int MAX_PAGE_SIZE = 1_000;

    private final IamTenantMapper mapper;

    public IamRetentionTenantProvider(IamTenantMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public RetentionTenantPage findTenantPage(Long afterTenantId, int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("limit must be between 1 and 1000");
        }
        List<Long> tenantIds = List.copyOf(mapper.findRetentionTenantIds(afterTenantId, limit));
        validateAscending(tenantIds, afterTenantId);
        Long nextAfterTenantId = tenantIds.isEmpty() ? null : tenantIds.getLast();
        return new RetentionTenantPage(tenantIds, nextAfterTenantId, tenantIds.size() == limit);
    }

    private static void validateAscending(List<Long> tenantIds, Long afterTenantId) {
        Long previous = afterTenantId;
        for (Long tenantId : tenantIds) {
            if (tenantId == null || previous != null && tenantId <= previous) {
                throw new IllegalStateException("retention tenant IDs must be ordered after the exclusive cursor");
            }
            previous = tenantId;
        }
    }
}
