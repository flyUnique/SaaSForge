package io.saasforge.retention.port;

import io.saasforge.retention.core.RetentionTenantPage;

public interface RetentionTenantProvider {

    RetentionTenantPage findTenantPage(Long afterTenantId, int limit);
}
