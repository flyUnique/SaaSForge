package io.saasforge.retention.port;

import java.util.List;

/** Supplies registered Apps for a tenant, including inactive Apps with retained data. */
@FunctionalInterface
public interface RetentionAppProvider {

    List<Long> findAppIds(Long tenantId);
}
