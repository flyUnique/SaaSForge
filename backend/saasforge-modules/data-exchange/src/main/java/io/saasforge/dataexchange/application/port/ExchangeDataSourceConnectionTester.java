package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.datasource.DataSourceConnectionTestResult;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

public interface ExchangeDataSourceConnectionTester {

    DataSourceConnectionTestResult test(
            Long appId,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version
    );

    /** Tests the frozen target configuration selected for preparation, without publishing the candidate. */
    DataSourceConnectionTestResult testBound(Long appId, ExchangeDataSource dataSource, ExchangeDataSourceVersion version,
                                           DataSourceConfigurationRevision revision);
    default DataSourceConnectionTestResult test(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion version) {
        return test(execution.context().appId(), source, version);
    }

    default DataSourceConnectionTestResult testBound(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion version, DataSourceConfigurationRevision revision) {
        return testBound(execution.context().appId(), source, version, revision);
    }
}
