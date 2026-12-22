package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

public record BiPublishedQuery(
        Long queryId,
        String queryCode,
        Long queryVersionId,
        int queryRevisionNo,
        String queryVersionDigest,
        Long dataSourceId,
        Long dataSourceVersionId,
        String dataSourceVersionDigest,
        String parameterSchemaSnapshot,
        String outputSchemaSnapshot,
        int maxRows,
        int queryTimeoutSeconds,
        String dataScopeResourceCode,
        BiDataScopeEnforcement dataScopeEnforcement,
        String securityScopeContractDigest
) {

    public BiPublishedQuery {
        BiContractSupport.requirePositive(queryId, "queryId");
        BiContractSupport.requireText(queryCode, "queryCode");
        BiContractSupport.requirePositive(queryVersionId, "queryVersionId");
        BiContractSupport.requirePositive(queryRevisionNo, "queryRevisionNo");
        BiContractSupport.requireDigest(queryVersionDigest, "queryVersionDigest");
        BiContractSupport.requirePositive(dataSourceId, "dataSourceId");
        BiContractSupport.requirePositive(dataSourceVersionId, "dataSourceVersionId");
        BiContractSupport.requireDigest(dataSourceVersionDigest, "dataSourceVersionDigest");
        BiContractSupport.requireText(parameterSchemaSnapshot, "parameterSchemaSnapshot");
        BiContractSupport.requireText(outputSchemaSnapshot, "outputSchemaSnapshot");
        BiContractSupport.requirePositive(maxRows, "maxRows");
        BiContractSupport.requirePositive(queryTimeoutSeconds, "queryTimeoutSeconds");
        BiContractSupport.requireText(dataScopeResourceCode, "dataScopeResourceCode");
        Objects.requireNonNull(dataScopeEnforcement, "dataScopeEnforcement");
        BiContractSupport.requireDigest(
                securityScopeContractDigest, "securityScopeContractDigest");
    }
}
