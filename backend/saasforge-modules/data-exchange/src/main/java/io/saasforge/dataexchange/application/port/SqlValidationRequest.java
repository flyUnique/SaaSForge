package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;

import java.util.Objects;

public record SqlValidationRequest(
        String sql,
        QueryDataScope dataScope,
        ExchangeDataSourceVersion dataSourceVersion,
        String outputSchemaJson,
        QuerySecurityScopeContract securityScopeContract,
        CanonicalDataScopeSet dataScopes
) {

    public SqlValidationRequest(
            String sql,
            QueryDataScope dataScope,
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        this(sql, dataScope, dataSourceVersion, null, null, null);
    }

    public SqlValidationRequest(
            String sql,
            QueryDataScope dataScope,
            ExchangeDataSourceVersion dataSourceVersion,
            String outputSchemaJson
    ) {
        this(sql, dataScope, dataSourceVersion, outputSchemaJson, null, null);
    }

    public SqlValidationRequest {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("SQL is required");
        }
        Objects.requireNonNull(dataScope, "dataScope");
        Objects.requireNonNull(dataSourceVersion, "dataSourceVersion");
        if (outputSchemaJson != null && outputSchemaJson.isBlank()) {
            throw new IllegalArgumentException("outputSchemaJson must not be blank");
        }
        if (securityScopeContract == null && dataScopes != null) {
            throw new IllegalArgumentException(
                    "contract-less validation must not receive canonical data scopes"
            );
        }
        if (securityScopeContract != null && dataScopes != null
                && !securityScopeContract.resourceCode().equals(dataScopes.resourceCode())) {
            throw new IllegalArgumentException("dataScopes resourceCode does not match the query contract");
        }
    }

    @Override
    public String toString() {
        return "SqlValidationRequest[dataScope=" + dataScope
                + ", dataSourceVersionId=" + dataSourceVersion.versionId()
                + ", tenantIsolationMode=" + dataSourceVersion.tenantIsolationMode()
                + "]";
    }
}
