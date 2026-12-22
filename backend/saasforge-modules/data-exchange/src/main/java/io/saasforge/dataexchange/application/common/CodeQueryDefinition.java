package io.saasforge.dataexchange.application.common;

import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;

import java.util.Objects;

public record CodeQueryDefinition(
        String queryCode,
        String sql,
        QueryDataScope dataScope,
        String dataSourceCode,
        String parameterSchemaJson,
        String outputSchemaJson,
        int maxRows,
        int queryTimeoutSeconds,
        QuerySecurityScopeContract securityScopeContract
) {

    public CodeQueryDefinition {
        requireText(queryCode, "queryCode");
        requireText(sql, "sql");
        Objects.requireNonNull(dataScope, "dataScope");
        if (dataScope == QueryDataScope.TENANT) {
            Objects.requireNonNull(securityScopeContract, "TENANT query requires securityScopeContract");
        }
        if (securityScopeContract != null && dataScope != QueryDataScope.TENANT) {
            throw new IllegalArgumentException("security scope contract requires tenant query scope");
        }
        requireText(dataSourceCode, "dataSourceCode");
        requireText(parameterSchemaJson, "parameterSchemaJson");
        requireText(outputSchemaJson, "outputSchemaJson");
        if (maxRows <= 0 || queryTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("query limits must be positive");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
