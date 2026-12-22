package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public record SqlQueryRequest(
        Long appId,
        Long tenantId,
        ExchangeQueryVersion queryVersion,
        ExchangeDataSourceVersion dataSourceVersion,
        Map<String, Object> userParameters,
        Map<String, Object> systemParameters,
        CanonicalDataScopeSet dataScopes,
        int fetchSize,
        int maxRows,
        Duration timeout,
        SqlResultReadGuard resultReadGuard,
        SqlConnectionBinding connectionBinding,
        SqlResultDeliveryMode deliveryMode,
        JdbcCredentialExecution execution
) {

    public SqlQueryRequest(Long appId, Long tenantId, ExchangeQueryVersion queryVersion,
            ExchangeDataSourceVersion dataSourceVersion, Map<String, Object> userParameters,
            Map<String, Object> systemParameters, CanonicalDataScopeSet dataScopes, int fetchSize, int maxRows,
            Duration timeout, SqlResultReadGuard resultReadGuard, SqlConnectionBinding connectionBinding,
            SqlResultDeliveryMode deliveryMode) {
        this(appId, tenantId, queryVersion, dataSourceVersion, userParameters, systemParameters, dataScopes, fetchSize,
                maxRows, timeout, resultReadGuard, connectionBinding, deliveryMode, null);
    }

    public SqlQueryRequest {
        Objects.requireNonNull(deliveryMode, "deliveryMode");
        if (deliveryMode == SqlResultDeliveryMode.STREAMING && resultReadGuard == null) {
            throw new IllegalArgumentException("streaming delivery requires an explicit result read guard");
        }
        Objects.requireNonNull(appId, "appId");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        if (connectionBinding != null && (!appId.equals(connectionBinding.context().appId())
                || !Objects.equals(tenantId, connectionBinding.context().tenantId()))) {
            throw new IllegalArgumentException("connection binding scope mismatch");
        }
        Objects.requireNonNull(queryVersion, "queryVersion");
        if (execution != null && (!appId.equals(execution.context().appId())
                || !Objects.equals(tenantId, execution.consumingTenantId())
                || !queryVersion.versionId().equals(execution.queryVersionId())
                || !queryVersion.contentDigest().equals(execution.queryDigest()))) {
            throw new IllegalArgumentException("query execution scope mismatch");
        }
        Objects.requireNonNull(dataSourceVersion, "dataSourceVersion");
        userParameters = Map.copyOf(Objects.requireNonNull(userParameters, "userParameters"));
        systemParameters = Map.copyOf(Objects.requireNonNull(systemParameters, "systemParameters"));
        Objects.requireNonNull(timeout, "timeout");
        if (queryVersion.dataScope() == QueryDataScope.TENANT
                && (tenantId == null || tenantId <= 0)) {
            throw new IllegalArgumentException("tenantId must be positive for tenant queries");
        }
        if (queryVersion.securityScopeContract() == null) {
            if (dataScopes != null) {
                throw new IllegalArgumentException(
                        "contract-less queries must not receive canonical data scopes"
                );
            }
        } else {
            Objects.requireNonNull(dataScopes, "dataScopes are required by the query security contract");
            if (!queryVersion.securityScopeContract().resourceCode().equals(dataScopes.resourceCode())) {
                throw new IllegalArgumentException("dataScopes resourceCode does not match the query contract");
            }
        }
        if (fetchSize <= 0 || maxRows <= 0 || maxRows > queryVersion.maxRows()) {
            throw new IllegalArgumentException("query limits are invalid");
        }
        if (timeout.isZero()
                || timeout.isNegative()
                || timeout.compareTo(Duration.ofSeconds(queryVersion.queryTimeoutSeconds())) > 0) {
            throw new IllegalArgumentException("timeout is invalid");
        }
    }

    @Override
    public String toString() {
        return "SqlQueryRequest[tenantBound=" + (tenantId != null)
                + ", queryVersionId=" + queryVersion.versionId()
                + ", dataSourceVersionId=" + dataSourceVersion.versionId()
                + ", fetchSize=" + fetchSize
                + ", maxRows=" + maxRows
                + ", timeout=" + timeout
                + "]";
    }
}
