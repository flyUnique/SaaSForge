package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;

import java.util.Objects;

public record PublishedQueryCatalogItem(
        Long queryId,
        String queryCode,
        Long queryVersionId,
        int queryRevisionNo,
        String queryVersionDigest,
        Long dataSourceId,
        Long dataSourceVersionId,
        String dataSourceVersionDigest,
        String parameterSchemaJson,
        String outputSchemaJson,
        int maxRows,
        int queryTimeoutSeconds,
        String dataScopeResourceCode,
        QueryScopeEnforcementMode dataScopeEnforcement,
        String securityScopeContractDigest
) {

    public PublishedQueryCatalogItem(
            Long queryId,
            String queryCode,
            Long queryVersionId,
            String queryVersionDigest,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            String parameterSchemaJson,
            String outputSchemaJson,
            int maxRows,
            int queryTimeoutSeconds,
            String dataScopeResourceCode,
            QueryScopeEnforcementMode dataScopeEnforcement,
            String securityScopeContractDigest
    ) {
        this(queryId, queryCode, queryVersionId, 1, queryVersionDigest, dataSourceId,
                dataSourceVersionId, dataSourceVersionDigest, parameterSchemaJson,
                outputSchemaJson, maxRows, queryTimeoutSeconds, dataScopeResourceCode,
                dataScopeEnforcement, securityScopeContractDigest);
    }

    public PublishedQueryCatalogItem {
        Objects.requireNonNull(queryId, "queryId");
        Objects.requireNonNull(queryCode, "queryCode");
        Objects.requireNonNull(queryVersionId, "queryVersionId");
        if (queryRevisionNo <= 0) {
            throw new IllegalArgumentException("queryRevisionNo must be positive");
        }
        Objects.requireNonNull(queryVersionDigest, "queryVersionDigest");
        Objects.requireNonNull(dataSourceId, "dataSourceId");
        Objects.requireNonNull(dataSourceVersionId, "dataSourceVersionId");
        Objects.requireNonNull(dataSourceVersionDigest, "dataSourceVersionDigest");
        Objects.requireNonNull(parameterSchemaJson, "parameterSchemaJson");
        Objects.requireNonNull(outputSchemaJson, "outputSchemaJson");
        Objects.requireNonNull(dataScopeResourceCode, "dataScopeResourceCode");
        Objects.requireNonNull(dataScopeEnforcement, "dataScopeEnforcement");
        Objects.requireNonNull(securityScopeContractDigest, "securityScopeContractDigest");
    }

    @Override
    public String toString() {
        return "PublishedQueryCatalogItem[queryId=" + queryId
                + ", queryCode=" + queryCode
                + ", queryVersionId=" + queryVersionId
                + ", dataSourceId=" + dataSourceId
                + ", dataSourceVersionId=" + dataSourceVersionId
                + ", maxRows=" + maxRows
                + ", queryTimeoutSeconds=" + queryTimeoutSeconds
                + ", dataScopeResourceCode=" + dataScopeResourceCode
                + ", dataScopeEnforcement=" + dataScopeEnforcement
                + "]";
    }
}
