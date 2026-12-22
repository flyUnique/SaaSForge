package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

/** Preparation mechanism only. The owned application must verify the original caller, exact candidate and frozen binding first. */
public interface PreparationDataSourceConnectionFactory {
    ExchangeDataSourceLease open(ExchangeDataSource source, ExchangeDataSourceVersion sealedVersion,
                                DataSourceConfigurationRevision frozenConfiguration);
    default ExchangeDataSourceLease open(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion sealedVersion, DataSourceConfigurationRevision revision) {
        return open(source, sealedVersion, revision);
    }
}
