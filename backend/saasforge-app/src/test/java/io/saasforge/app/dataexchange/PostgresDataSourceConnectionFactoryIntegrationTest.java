package io.saasforge.app.dataexchange;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class JdbcDataSourceConnectionFactoryIntegrationTest {

    private static final Long APP_ID = 2L;
    private static final Long TENANT_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void hikariPoolUsesGeneratedPostgresSettingsAndEvictionCreatesANewPhysicalConnection() throws Exception {
        createWriteProbe();
        DataExchangeProperties properties = properties();
        ExchangeDataSourceVersion version = publishedVersion();
        ExchangeDataSource source = new ExchangeDataSource(101L, APP_ID, "integration-reporting", MetadataScope.TENANT, TENANT_ID, version.versionId(), true, NOW, NOW);
        ExchangeDataSourceRepository repository = mock(ExchangeDataSourceRepository.class);
        when(repository.findForAcquisition(APP_ID, source.dataSourceId())).thenReturn(Optional.of(source));
        when(repository.findVersionForAcquisition(
                APP_ID,
                source.dataSourceId(),
                version.versionId(),
                version.contentDigest()
        ))
                .thenReturn(Optional.of(version));
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher()
        );

        try (JdbcDataSourceConnectionFactory factory = new JdbcDataSourceConnectionFactory(
                repository,
                resolver,
                properties
        ); ExchangeDataSourceLease firstLease = factory.acquire(APP_ID, version, TENANT_ID)) {
            Connection first = firstLease.connection();
            long firstPid = queryLong(first, "select pg_backend_pid()");
            assertThat(first.isReadOnly()).isTrue();
            assertThat(queryText(first, "show statement_timeout")).isIn("3s", "3000ms");
            assertThat(queryText(first, "show lock_timeout")).isIn("1s", "1000ms");
            assertThat(queryText(first, "show default_transaction_read_only")).isEqualTo("on");
            assertThatThrownBy(() -> executeUpdate(
                    first,
                    "insert into data_exchange_write_probe(id) values (1)"
            )).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> executeUpdate(
                    first,
                    "create table data_exchange_ddl_probe(id bigint primary key)"
            )).isInstanceOf(SQLException.class);

            factory.evict(version.versionId());
            try (ExchangeDataSourceLease secondLease = factory.acquire(APP_ID, version, TENANT_ID)) {
                Connection second = secondLease.connection();
                assertThat(queryLong(second, "select pg_backend_pid()")).isNotEqualTo(firstPid);
                assertThat(queryLong(second, "select 1")).isEqualTo(1L);
            }
            assertThat(queryLong(first, "select 1")).isEqualTo(1L);
        } finally {
            properties.close();
            dropWriteProbes();
        }
    }

    private static DataExchangeProperties properties() {
        DataExchangeProperties properties = new DataExchangeProperties();
        properties.getLimits().setMaxPoolSize(1);
        properties.getLimits().setMaxCachedPools(2);
        properties.getLimits().setConnectionTimeoutMillis(5_000);
        properties.getLimits().setStatementTimeoutMillis(3_000);
        properties.getLimits().setLockTimeoutMillis(1_000);
        properties.getLimits().setFetchSize(100);
        DataExchangeProperties.Source source = new DataExchangeProperties.Source();
        source.setHost(POSTGRES.getHost());
        source.setPort(POSTGRES.getMappedPort(5432));
        source.setDatabase(POSTGRES.getDatabaseName());
        source.setSslMode("DISABLE");
        source.setUsername(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword().toCharArray());
        properties.getSources().put("integration-postgres", source);
        return properties;
    }

    private static ExchangeDataSourceVersion publishedVersion() {
        ExchangeDataSourceVersion draft = ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.integration-postgres",
                "{}",
                "{\"maxPoolSize\":1,\"connectionTimeout\":5000,"
                        + "\"statementTimeout\":3000,\"lockTimeout\":1000,\"fetchSize\":100}",
                TenantIsolationMode.DATABASE_POLICY,
                701L,
                NOW
        );
        return draft.submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2));
    }

    private static ExchangeSecretCipher rejectingCipher() {
        return new ExchangeSecretCipher() {
            @Override
            public EncryptedSecret encrypt(SecretPlaintext plaintext, SecretContext context) {
                throw new AssertionError("cipher must not be used for CONFIG_REF");
            }

            @Override
            public SecretPlaintext decrypt(EncryptedSecret encryptedSecret, SecretContext context) {
                throw new AssertionError("cipher must not be used for CONFIG_REF");
            }

            @Override
            public void close() {
            }
        };
    }

    private static long queryLong(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }

    private static void executeUpdate(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static void createWriteProbe() throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        ); Statement statement = connection.createStatement()) {
            statement.execute("create table data_exchange_write_probe(id bigint primary key)");
        }
    }

    private static void dropWriteProbes() throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        ); Statement statement = connection.createStatement()) {
            statement.execute("drop table if exists data_exchange_ddl_probe");
            statement.execute("drop table if exists data_exchange_write_probe");
        }
    }

    private static String queryText(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getString(1);
        }
    }
}
