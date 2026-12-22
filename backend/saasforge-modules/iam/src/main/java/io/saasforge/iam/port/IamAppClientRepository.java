package io.saasforge.iam.port;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Optional;

public interface IamAppClientRepository {

    Optional<IamAppClient> findByClientCode(String clientCode);

    boolean isTenantAppActive(Long tenantId, Long appId);

    List<TenantContext> filterTenantsWithActiveApp(List<TenantContext> tenants, Long appId);
}
