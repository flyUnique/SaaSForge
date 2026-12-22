package io.saasforge.contract.adapter.retention;

import io.saasforge.retention.port.RetentionReferenceGuard;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Keeps the actual execution referenced by immutable installation preview requests and proofs. */
public final class ContractInstallationPreviewRetentionGuard implements RetentionReferenceGuard {
    private final NamedParameterJdbcTemplate jdbc;

    public ContractInstallationPreviewRetentionGuard(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(jdbc, "jdbc must not be null"));
    }

    @Override
    public String targetCode() {
        return "async-job";
    }

    @Override
    public boolean supports(String targetCode) {
        return "async-job".equals(targetCode) || "async-job-failed".equals(targetCode);
    }

    @Override
    public Set<Long> blockedResourceIds(Long tenantId, Set<Long> resourceIds, Instant now) {
        if (tenantId == null || tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (resourceIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.queryForList("""
                select j.job_id from async_job j
                where j.tenant_id=:tenantId and j.job_id in (:ids)
                  and (exists (
                    select 1 from contract_installation_preview_request r
                    where r.async_job_id=j.job_id and r.app_id=j.source_app_id
                      and r.operation_tenant_id=j.tenant_id
                  ) or exists (
                    select 1 from contract_installation_preview_proof p
                    join contract_installation_preview_request r on r.id=p.request_id and r.app_id=p.app_id
                    where p.async_job_id=j.job_id and p.app_id=j.source_app_id
                      and r.operation_tenant_id=j.tenant_id
                  ))
                """, Map.of("tenantId", tenantId, "ids", resourceIds), Long.class));
    }
}
