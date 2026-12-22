package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;

import java.util.Objects;

public record SqlOutputSchemaInferenceRequest(
        Long appId,
        String sql,
        QueryDataScope dataScope,
        ExchangeDataSourceVersion dataSourceVersion,
        Long tenantId,
        JdbcCredentialExecution execution
) {

    public SqlOutputSchemaInferenceRequest(Long appId, String sql, QueryDataScope dataScope,
            ExchangeDataSourceVersion dataSourceVersion, Long tenantId) {
        this(appId, sql, dataScope, dataSourceVersion, tenantId, null);
    }

    public SqlOutputSchemaInferenceRequest {
        Objects.requireNonNull(appId, "appId");
        if (execution != null && (!appId.equals(execution.context().appId())
                || !Objects.equals(tenantId, execution.consumingTenantId()))) {
            throw new IllegalArgumentException("inference execution scope mismatch");
        }
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("sql is required");
        }
        Objects.requireNonNull(dataScope, "dataScope");
        Objects.requireNonNull(dataSourceVersion, "dataSourceVersion");
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
    }
}
