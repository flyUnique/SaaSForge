package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

public interface DataSourceConnectionFactory extends AutoCloseable {

    ExchangeDataSourceLease acquire(Long appId, ExchangeDataSourceVersion version, Long tenantId);

    default ExchangeDataSourceLease acquire(JdbcCredentialExecution execution, ExchangeDataSourceVersion version) {
        return acquire(execution.context().appId(), version, execution.consumingTenantId());
    }

    void evict(Long versionId);

    @Override
    void close();
}
