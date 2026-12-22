package io.saasforge.iam.port;

import io.saasforge.iam.core.tenant.IamUserTenant;

import java.util.List;
import java.util.Optional;

public interface IamUserTenantRepository {

    void save(IamUserTenant membership);

    List<IamUserTenant> findByUserId(Long userId);

    List<IamUserTenant> findActiveByUserId(Long userId);

    Optional<IamUserTenant> findActive(Long userId, Long tenantId);

    Optional<IamUserTenant> find(Long userId, Long tenantId);

    List<IamUserTenant> findByTenantId(Long tenantId);

    void deleteByTenantId(Long tenantId);
}
