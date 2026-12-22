package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.datasource.DataSourceConnectionTestResult;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Objects;

public final class JdbcDataSourceConnectionTester implements ExchangeDataSourceConnectionTester {

    private final JdbcConnectionPropertiesResolver resolver;

    private final JdbcManagedCredentialPort credentials;
    private final JdbcManagedConnections managed;

    public JdbcDataSourceConnectionTester(JdbcConnectionPropertiesResolver resolver) {
        this(resolver, null);
    }

    public JdbcDataSourceConnectionTester(JdbcConnectionPropertiesResolver resolver, JdbcManagedCredentialPort credentials) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.credentials = credentials;
        this.managed = new JdbcManagedConnections(resolver, credentials);
    }

    @Override
    public DataSourceConnectionTestResult test(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion version) {
        if (!resolver.managed(version)) return test(execution.context().appId(), source, version);
        if (credentials == null) return failure(version);
        return credentials.findDefault(source.owner(), version)
                .map(revision -> testBound(execution, source, version, revision)).orElseGet(() -> failure(version));
    }

    @Override
    public DataSourceConnectionTestResult testBound(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion version, DataSourceConfigurationRevision revision) {
        if (!resolver.managed(version)) return testBound(execution.context().appId(), source, version, revision);
        try {
            var context = JdbcConnectionOpener.boundContext(execution.context().appId(), source, version, revision);
            var authorized = managed.authorize(execution, version, context, revision);
            try (Connection connection = JdbcConnectionAdmission.guard(authorized.connect(), authorized::admit)) {
                probe(connection, JdbcDatabaseStrategies.require(version.databaseType()), authorized.limits());
            }
            return success(version);
        } catch (RuntimeException | java.sql.SQLException rejected) {
            return failure(version);
        }
    }

    @Override
    public DataSourceConnectionTestResult test(
            Long appId,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version
    ) {
        Objects.requireNonNull(dataSource, "dataSource");
        requireApp(appId, dataSource);
        Objects.requireNonNull(version, "version");
        return testResolved(version, () -> resolver.resolve(version, secretContext(dataSource, version)));
    }

    @Override
    public DataSourceConnectionTestResult testBound(Long appId, ExchangeDataSource dataSource, ExchangeDataSourceVersion version,
                                                   DataSourceConfigurationRevision revision) {
        Objects.requireNonNull(dataSource, "dataSource");
        requireApp(appId, dataSource);
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(revision, "revision");
        return testResolved(version, () -> resolver.resolveBound(version,
                JdbcConnectionOpener.boundContext(appId, dataSource, version, revision), revision));
    }

    private static void requireApp(Long appId, ExchangeDataSource source) {
        if (!Objects.equals(appId, source.appId())) {
            throw new IllegalArgumentException("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        }
    }

    private static DataSourceConnectionTestResult testResolved(ExchangeDataSourceVersion version,
            java.util.function.Supplier<ResolvedJdbcConnectionProperties> configuration) {
        try (ResolvedJdbcConnectionProperties resolved = configuration.get()) {
            try (Connection connection = JdbcConnectionOpener.open(resolved)) {
                probe(connection, resolved.strategy(), resolved.limits());
            }
            return success(version);
        } catch (RuntimeException | java.sql.SQLException exception) {
            return failure(version);
        }
    }

    private static void probe(Connection connection, JdbcDatabaseStrategy strategy, ResolvedResourceLimits limits)
            throws java.sql.SQLException {
        strategy.beginRead(connection, limits.statementTimeoutMillis(), limits.lockTimeoutMillis());
        try (Statement statement = connection.createStatement()) {
            strategy.configureStatement(statement, limits.statementTimeoutMillis(), limits.lockTimeoutMillis());
            statement.execute("select 1");
        }
        strategy.completeRead(connection);
    }

    private static DataSourceConnectionTestResult success(ExchangeDataSourceVersion version) {
        return DataSourceConnectionTestResult.succeeded(version.versionId(), "连接测试成功");
    }

    private static DataSourceConnectionTestResult failure(ExchangeDataSourceVersion version) {
        return DataSourceConnectionTestResult.failed(version.versionId(), "连接测试失败，请检查数据源配置或服务端网络");
    }

    private static SecretContext secretContext(ExchangeDataSource dataSource, ExchangeDataSourceVersion version) {
        return new SecretContext(dataSource.dataSourceId(), version.versionId(), dataSource.owner());
    }
}
