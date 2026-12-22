package io.saasforge.dataexchange.application.port;

import io.saasforge.security.SecurityContext;

public interface BoundDataSourceConnectionFactory {

    ExchangeDataSourceLease openBound(
            SecurityContext context,
            Long dataSourceVersionId,
            Long configRevisionId
    );
    default ExchangeDataSourceLease openBound(JdbcCredentialExecution execution, Long versionId, Long revisionId) {
        return openBound(execution.context(), versionId, revisionId);
    }
}
