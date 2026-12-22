package io.saasforge.iam.port;

import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;

import java.util.Collection;
import java.util.List;

public interface IamAppRepository {

    List<IamApp> findActiveApps();

    List<IamApp> findByIds(Collection<Long> appIds);

    List<IamTenantAppGrant> findGrantsByTenantId(Long tenantId);

    void replaceGrants(Long tenantId, List<IamTenantAppGrant> grants);

    void deleteGrantsByTenantId(Long tenantId);
}
