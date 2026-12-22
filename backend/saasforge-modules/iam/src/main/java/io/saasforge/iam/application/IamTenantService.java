package io.saasforge.iam.application;

import java.util.List;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Optional;

public class IamTenantService {

    private static final Logger log = LoggerFactory.getLogger(IamTenantService.class);
    private static final long DEFAULT_TENANT_VERSION = 1;

    private final IamTenantRepository tenantRepository;

    public IamTenantService(IamTenantRepository tenantRepository) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository, "tenantRepository must not be null");
    }

    public TenantContext requireActiveTenantContext(Long tenantId) {
        if (tenantId == null) {
            log.warn("iamTenantResolveFailed reason=missing");
            throw new IamAuthenticationException("tenant is required");
        }
        IamTenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> {
                    log.warn("iamTenantResolveFailed tenantId={} reason=not_found", tenantId);
                    return new IamAuthenticationException("tenant not found");
                });
        if (tenant.status() != IamTenantStatus.ACTIVE) {
            log.warn("iamTenantResolveFailed tenantId={} status={} reason=inactive", tenantId, tenant.status());
            throw new IamAuthenticationException("tenant is not active");
        }
        log.debug("iamTenantResolved tenantId={} status={} version={}", tenantId, tenant.status(), DEFAULT_TENANT_VERSION);
        return tenant.toTenantContext(DEFAULT_TENANT_VERSION);
    }

    public List<TenantContext> findActiveTenantContexts(Long userId, Long appId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        return tenantRepository.findActiveForUserApp(userId, appId).stream()
                .map(tenant -> tenant.toTenantContext(DEFAULT_TENANT_VERSION))
                .toList();
    }

    public Optional<TenantContext> findActiveTenantContext(Long tenantId) {
        if (tenantId == null) {
            log.debug("iamTenantOptionalResolveSkipped reason=missing");
            return Optional.empty();
        }
        Optional<TenantContext> context = tenantRepository.findById(tenantId)
                .filter(tenant -> tenant.status() == IamTenantStatus.ACTIVE)
                .map(tenant -> tenant.toTenantContext(DEFAULT_TENANT_VERSION));
        log.debug("iamTenantOptionalResolved tenantId={} found={}", tenantId, context.isPresent());
        return context;
    }


}
