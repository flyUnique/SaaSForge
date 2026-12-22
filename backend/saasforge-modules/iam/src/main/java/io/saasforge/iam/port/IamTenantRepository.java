package io.saasforge.iam.port;

import io.saasforge.iam.core.tenant.IamTenant;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface IamTenantRepository {

    void save(IamTenant tenant);

    Optional<IamTenant> findById(Long tenantId);

    Optional<IamTenant> findByCode(String tenantCode);

    /** Current active memberships, tenants, App grants and the App itself, read in one bounded query. */
    List<IamTenant> findActiveForUserApp(Long userId, Long appId);

    List<IamTenant> findAll();

    IamTenantCandidatePage pageCandidates(Long appId, String keyword, List<Long> ids, long offset, int limit);

    /** Reads the active App audience as a single snapshot, without paging tenant candidates. */
    Set<Long> findActiveTenantIdsByAppId(Long appId);

    void delete(Long tenantId);
}
