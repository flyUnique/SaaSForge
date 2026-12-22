package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.FesodSpreadsheetAdapter;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.TemporaryExchangeFileManager;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlOutputSchemaInferer;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlQueryExecutor;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlSafetyValidator;
import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.SqlResultDeliveryMode;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class JdbcMultiDatabaseIntegrationTest {
    @TempDir
    Path exportDirectory;

    private static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    private static final String PASSWORD = "exchange-test-only";
    private static final String POLICY = "{\"schemas\":[\"reporting\"],\"tables\":[\"reporting.record\"],"
            + "\"functions\":[\"getSetting\",\"toInt64\",\"reporting.read_timeout\",\"reporting.delayed_read\",\"delayed_read\"],\"statementTimeout\":3000,\"lockTimeout\":1000,\"fetchSize\":2}";
    private static final String SQL = "select r.id as id, r.large_id as large_id, r.amount as amount, r.note as note "
            + "from reporting.record r where r.tenant_id=:__tenantId and r.source_app_id=:__appId "
            + "and (r.org_id in (:__orgIds) or r.owner_id=:__principalId) order by r.id";
    private static final String OUTPUT = "[{\"name\":\"id\",\"type\":\"integer\"},"
            + "{\"name\":\"large_id\",\"type\":\"integer\"},{\"name\":\"amount\",\"type\":\"number\"},"
            + "{\"name\":\"note\",\"type\":\"string\"}]";

    @Container
    static final GenericContainer<?> MYSQL = new GenericContainer<>(
            "mysql@sha256:c592c15aaf4a1961e15d82eb31ea5987dda862d1c4b1e93424438c0e91dc1f8d")
            .withEnv("MYSQL_ROOT_PASSWORD", PASSWORD).withEnv("MYSQL_ROOT_HOST", "%")
            .withEnv("MYSQL_DATABASE", "reporting").withEnv("MYSQL_USER", "reader")
            .withEnv("MYSQL_PASSWORD", PASSWORD).withExposedPorts(3306)
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*\\n", 1))
            .withStartupTimeout(Duration.ofMinutes(3));

    @Container
    static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:26.8.36.3")
            .withEnv("CLICKHOUSE_USER", "admin").withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withEnv("CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT", "1").withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping").forPort(8123)).withStartupTimeout(Duration.ofMinutes(2));

    @BeforeAll
    static void fixtures() throws Exception {
        for (String type : List.of("MYSQL", "CLICKHOUSE")) {
            var adminProperties = new java.util.Properties();
            adminProperties.setProperty("user", type.equals("MYSQL") ? "root" : "admin");
            adminProperties.setProperty("password", PASSWORD);
            try (Connection connection = JdbcDatabaseStrategies.require(type).open(adminUrl(type), adminProperties);
                 var statement = connection.createStatement()) {
                if (type.equals("MYSQL")) {
                    statement.execute("CREATE FUNCTION reporting.read_timeout() RETURNS BIGINT DETERMINISTIC NO SQL RETURN @@max_execution_time");
                    statement.execute("CREATE FUNCTION reporting.delayed_read() RETURNS BIGINT DETERMINISTIC NO SQL RETURN SLEEP(2)");
                    statement.execute("CREATE TABLE reporting.record(id BIGINT, tenant_id BIGINT, source_app_id BIGINT,"
                            + "org_id BIGINT, owner_id BIGINT, large_id BIGINT UNSIGNED, amount DECIMAL(20,4), note VARCHAR(40))");
                } else {
                    statement.execute("CREATE DATABASE reporting");
                    statement.execute("CREATE TABLE reporting.record(id Int64, tenant_id Int64, source_app_id Int64,"
                            + "org_id Int64, owner_id Int64, large_id UInt64, amount Decimal(20,4), note Nullable(String)) ENGINE=Memory");
                    statement.execute("CREATE FUNCTION delayed_read AS () -> toInt64(sleep(2))");
                    statement.execute("CREATE USER reader IDENTIFIED WITH sha256_password BY '" + PASSWORD
                            + "' SETTINGS readonly=1, allow_ddl=0, timeout_overflow_mode='break' CHANGEABLE_IN_READONLY, timeout_before_checking_execution_speed=0 CHANGEABLE_IN_READONLY, lock_acquire_timeout=120 CHANGEABLE_IN_READONLY, max_execution_time=3 CHANGEABLE_IN_READONLY");
                    statement.execute("GRANT SELECT ON reporting.* TO reader");
                }
                statement.execute("INSERT INTO reporting.record VALUES"
                        + "(1,41,2,3,702,18446744073709551615,1234567890123456.1234,NULL),"
                        + "(2,41,2,5,701,12,2.5000,'self'),(3,42,2,3,701,13,3.0000,'other tenant'),"
                        + "(4,41,3,3,701,14,4.0000,'other app')");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL", "CLICKHOUSE"})
    void realConnectionsInferenceStreamingAndFrozenConfiguration(String type) throws Exception {
        for (CredentialMode mode : List.of(CredentialMode.CONFIG_REF, CredentialMode.ENCRYPTED_DB)) {
            try (Fixture fixture = new Fixture(type, mode, 2L)) {
                assertThat(new JdbcDataSourceConnectionTester(fixture.resolver)
                        .test(2L, fixture.source, fixture.version).status()).isEqualTo("SUCCEEDED");
                var columns = new JdbcSqlOutputSchemaInferer(fixture.factory, fixture.validator, fixture.mapper)
                        .infer(new SqlOutputSchemaInferenceRequest(2L, SQL, QueryDataScope.TENANT, fixture.version, 41L));
                assertThat(columns).extracting(column -> column.name()).containsExactly("id", "large_id", "amount", "note");
                assertThat(columns).extracting(column -> column.type())
                        .containsExactly("INTEGER", "INTEGER", "DECIMAL", "STRING");
                assertThatThrownBy(() -> new JdbcSqlOutputSchemaInferer(fixture.factory, fixture.validator, fixture.mapper)
                        .infer(new SqlOutputSchemaInferenceRequest(2L, SQL + ";", QueryDataScope.TENANT, fixture.version, 41L)))
                        .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
                assertThatThrownBy(() -> fixture.readSql(2L, 41L, List.of(3L), true, 10, SQL + ";"))
                        .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
                List<Map<String, Object>> rows = fixture.read(2L, 41L, List.of(3L), true, 10);
                assertThat(rows).extracting(row -> ((Number) row.get("id")).longValue()).containsExactly(1L, 2L);
                assertThat(rows.getFirst().get("large_id")).isEqualTo(new BigInteger("18446744073709551615"));
                assertThat(rows.getFirst().get("amount")).isEqualTo(new BigDecimal("1234567890123456.1234"));
                assertThat(rows.getFirst()).containsEntry("note", null);
                verifyExactExportFiles(rows.getFirst());
                assertThat(fixture.read(2L, 41L, List.of(), false, 10)).isEmpty();
                assertThat(fixture.read(2L, 41L, List.of(), true, 10)).extracting(row -> ((Number) row.get("id")).longValue())
                        .containsExactly(2L);
                assertThatThrownBy(() -> fixture.read(2L, 41L, List.of(3L), true, 1))
                        .hasMessage("EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED");
                assertThat(fixture.read(2L, 41L, List.of(3L), false, 10)).hasSize(1);
                assertThatThrownBy(() -> fixture.read(3L, 41L, List.of(3L), true, 10)).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> fixture.read(2L, 42L, List.of(3L), true, 10)).isInstanceOf(RuntimeException.class);

                var captured = fixture.resolver.capture(fixture.version, fixture.secretContext);
                var revision = new DataSourceConfigurationRevision(901L, 2L, fixture.source.dataSourceId(),
                        fixture.version.versionId(), fixture.version.contentDigest(), MetadataScope.TENANT, 41L,
                        false, captured.connectionSnapshotJson(), captured.configurationIdentityDigest(),
                        captured.secret(), 701L, NOW, null);
                when(fixture.revisions.find(2L, 901L)).thenReturn(Optional.of(revision));
                fixture.activeRevisionId = 901L;
                fixture.activeBindingDigest = revision.configurationIdentityDigest();
                assertThat(fixture.read(2L, 41L, List.of(3L), true, 10)).hasSize(2);
                var preparedColumns = new JdbcSqlOutputSchemaInferer(fixture.factory, fixture.validator, fixture.mapper)
                        .inferPrepared(new SqlOutputSchemaInferenceRequest(2L, SQL, QueryDataScope.TENANT, fixture.version, 41L),
                                new JdbcPreparationConnectionFactory(fixture.resolver).open(fixture.source, fixture.version, revision));
                assertThat(preparedColumns).hasSize(4);
                assertThat(new JdbcDataSourceConnectionTester(fixture.resolver)
                        .testBound(2L, fixture.source, fixture.version, revision).status()).isEqualTo("SUCCEEDED");
                try (var lease = fixture.factory.openBound(context(2L), fixture.version.versionId(), 901L);
                     var statement = lease.connection().createStatement()) {
                    assertThatThrownBy(() -> statement.execute("DELETE FROM reporting.record"))
                            .isInstanceOf(SQLException.class);
                }
                when(fixture.revisions.find(2L, 901L)).thenReturn(Optional.of(revision.revoke(NOW.plusSeconds(1))));
                assertThatThrownBy(() -> fixture.factory.openBound(context(2L), fixture.version.versionId(), 901L))
                        .isInstanceOf(RuntimeException.class);
            }
        }
        try (Fixture secondApp = new Fixture(type, CredentialMode.CONFIG_REF, 3L)) {
            assertThat(secondApp.read(3L, 41L, List.of(3L), true, 10))
                    .extracting(row -> ((Number) row.get("id")).longValue()).containsExactly(4L);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL", "CLICKHOUSE"})
    void sourceCannotOverwriteEffectiveModuleTimeoutAndAmbiguousGuardsFail(String type) throws Exception {
        try (Fixture fixture = new Fixture(type, CredentialMode.CONFIG_REF, 2L)) {
            fixture.properties.getLimits().setStatementTimeoutMillis(1000);
            String budget = type.equals("MYSQL") ? "reporting.read_timeout()" : "toInt64(getSetting('max_execution_time'))";
            String sql = SQL.replace("select r.id as id", "select " + budget + " as id");
            var rows = fixture.readSql(2L, 41L, List.of(3L), true, 10, sql);
            assertThat(rows).isNotEmpty();
            assertThat(((Number) rows.getFirst().get("id")).longValue()).isEqualTo(type.equals("MYSQL") ? 1000L : 1L);
            var captured = fixture.resolver.capture(fixture.version, fixture.secretContext);
            var revision = new DataSourceConfigurationRevision(901L, 2L, fixture.source.dataSourceId(),
                    fixture.version.versionId(), fixture.version.contentDigest(), MetadataScope.TENANT, 41L,
                    false, captured.connectionSnapshotJson(), captured.configurationIdentityDigest(), captured.secret(), 701L, NOW, null);
            when(fixture.revisions.find(2L, 901L)).thenReturn(Optional.of(revision));
            fixture.activeRevisionId = 901L;
            fixture.activeBindingDigest = revision.configurationIdentityDigest();
            fixture.properties.getLimits().setStatementTimeoutMillis(30000);
            assertThat(((Number) fixture.readSql(2L, 41L, List.of(3L), true, 10, sql).getFirst().get("id")).longValue())
                    .isEqualTo(type.equals("MYSQL") ? 1000L : 1L);
            try (var prepared = new JdbcPreparationConnectionFactory(fixture.resolver).open(fixture.source, fixture.version, revision)) {
                assertThat(prepared.executionLimits().statementTimeoutMillis()).isEqualTo(1000);
            }
            assertThatThrownBy(() -> fixture.readSql(2L, 41L, List.of(3L), true, 10,
                    SQL.replace(" order by", " and 0 || 1 order by")))
                    .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL", "CLICKHOUSE"})
    void actualTimeoutFailsAndNextReadRemainsUsable(String type) throws Exception {
        try (Fixture fixture = new Fixture(type, CredentialMode.CONFIG_REF, 2L)) {
            fixture.properties.getLimits().setStatementTimeoutMillis(500);
            String delay = type.equals("MYSQL") ? "reporting.delayed_read()" : "delayed_read()";
            long started = System.nanoTime();
            assertThatThrownBy(() -> fixture.readSql(2L, 41L, List.of(3L), true, 10,
                    SQL.replace("r.id as id", delay + " as id")))
                    .hasMessage("EXCHANGE_QUERY_TIMEOUT");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
            assertThat(fixture.read(2L, 41L, List.of(3L), true, 10)).hasSize(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLICKHOUSE"})
    void clickHouseForcesCompleteResultsAndEffectiveLockBudget(String type) throws Exception {
        try (Fixture fixture = new Fixture(type, CredentialMode.CONFIG_REF, 2L)) {
            fixture.properties.getLimits().setLockTimeoutMillis(1000);
            String sql = SQL.replace("r.id as id", "toInt64(getSetting('lock_acquire_timeout')) as id")
                    .replace("r.note as note", "getSetting('timeout_overflow_mode') as note");
            var rows = fixture.readSql(2L, 41L, List.of(3L), true, 10, sql);
            assertThat(rows).allSatisfy(row -> {
                assertThat(((Number) row.get("id")).longValue()).isEqualTo(1L);
                assertThat(row.get("note")).isEqualTo("throw");
            });
        }
    }

    private static String adminUrl(String type) {
        return type.equals("MYSQL")
                ? "jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(3306) + "/reporting?sslMode=REQUIRED"
                : "jdbc:clickhouse:http://" + CLICKHOUSE.getHost() + ":" + CLICKHOUSE.getMappedPort(8123) + "/default";
    }

    private void verifyExactExportFiles(Map<String, Object> queriedRow) throws Exception {
        var headers = List.of("id", "large_id", "amount", "note");
        Map<String, String> cells = new LinkedHashMap<>();
        headers.forEach(header -> cells.put(header,
                queriedRow.get(header) == null ? "" : queriedRow.get(header).toString()));
        var adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(exportDirectory));
        for (var format : List.of(SpreadsheetFormat.CSV, SpreadsheetFormat.XLSX)) {
            try (var file = adapter.writeDirect(new SpreadsheetWriteRequest(format, "Data", headers, 10, "precision"),
                    consumer -> consumer.accept(new SpreadsheetBatch(List.of(new SpreadsheetRow(1, cells)))))) {
                if (format == SpreadsheetFormat.CSV) {
                    assertThat(Files.readString(file.path()))
                            .contains("18446744073709551615,1234567890123456.1234");
                } else {
                    try (var workbook = new XSSFWorkbook(Files.newInputStream(file.path()))) {
                        var row = workbook.getSheetAt(0).getRow(1);
                        assertThat(row.getCell(1).getStringCellValue()).isEqualTo("18446744073709551615");
                        assertThat(row.getCell(2).getStringCellValue()).isEqualTo("1234567890123456.1234");
                    }
                }
            }
        }
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(41L, "tenant-41", "INTERNAL", "Tenant 41", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 701L, "Reader", "INTERNAL"),
                Set.of(), Set.of(), List.of(), null, Set.of(3L), Set.of(), "11111111111111111111111111111111");
    }

    private static final class Fixture implements AutoCloseable {
        final JsonMapper mapper = new JsonMapper();
        final AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                Map.of("test", new byte[32]), "test", new SecureRandom());
        final DataExchangeProperties properties = new DataExchangeProperties();
        final ExchangeDataSourceRepository repository = mock(ExchangeDataSourceRepository.class);
        final DataSourceConfigurationRevisionRepository revisions = mock(DataSourceConfigurationRevisionRepository.class);
        final JdbcSqlSafetyValidator validator = new JdbcSqlSafetyValidator(mapper);
        final JdbcConnectionPropertiesResolver resolver;
        final JdbcDataSourceConnectionFactory factory;
        final ExchangeDataSource source;
        final ExchangeDataSourceVersion version;
        final SecretContext secretContext;
        Long activeRevisionId;
        String activeBindingDigest;

        Fixture(String type, CredentialMode mode, Long appId) throws Exception {
            var container = type.equals("MYSQL") ? MYSQL : CLICKHOUSE;
            int port = container.getMappedPort(type.equals("MYSQL") ? 3306 : 8123);
            String ssl = type.equals("MYSQL") ? "REQUIRE" : "DISABLE";
            source = new ExchangeDataSource(101L + appId, appId, "reporting", MetadataScope.TENANT,
                    41L, 201L + appId, true, NOW, NOW);
            secretContext = new SecretContext(source.dataSourceId(), 201L + appId, source.owner());
            EncryptedCredentialEnvelope envelope = null;
            if (mode == CredentialMode.ENCRYPTED_DB) {
                try (var plain = new SecretPlaintext("reader", PASSWORD.toCharArray(), Map.of())) {
                    var encrypted = cipher.encrypt(plain, secretContext);
                    envelope = new EncryptedCredentialEnvelope(encrypted.ciphertext(), encrypted.iv(), encrypted.keyVersion());
                }
            } else {
                var named = new DataExchangeProperties.Source();
                named.setDatabaseType(type); named.setHost(container.getHost()); named.setPort(port);
                named.setDatabase("reporting"); named.setSslMode(ssl); named.setUsername("reader");
                named.setPassword(PASSWORD.toCharArray()); properties.getSources().put("reader", named);
            }
            String connection = mode == CredentialMode.CONFIG_REF ? "{}" : mapper.writeValueAsString(
                    Map.of("host", container.getHost(), "port", port, "database", "reporting", "sslMode", ssl));
            version = ExchangeDataSourceVersion.draft(201L + appId, source.dataSourceId(), 1,
                    ExchangeConfigSource.ONLINE, type, mode, mode == CredentialMode.CONFIG_REF
                            ? "saasforge.data-exchange.sources.reader" : null, envelope, connection, POLICY,
                    TenantIsolationMode.SQL_GUARD, 701L, NOW).submit(702L, NOW).approve(703L, NOW);
            when(repository.findForAcquisition(appId, source.dataSourceId())).thenReturn(Optional.of(source));
            when(repository.findVersionForAcquisition(appId, source.dataSourceId(), version.versionId(), version.contentDigest()))
                    .thenReturn(Optional.of(version));
            when(repository.findVersion(appId, 41L, version.versionId())).thenReturn(Optional.of(version));
            resolver = new JdbcConnectionPropertiesResolver(mapper, properties, cipher);
            factory = new JdbcDataSourceConnectionFactory(repository, revisions, resolver, properties);
        }

        List<Map<String, Object>> read(Long appId, Long tenantId, List<Long> orgIds, boolean self, int maxRows) {
            return readSql(appId, tenantId, orgIds, self, maxRows, SQL);
        }

        List<Map<String, Object>> readSql(Long appId, Long tenantId, List<Long> orgIds, boolean self, int maxRows, String sql) {
            var contract = new QuerySecurityScopeContract("bi:dataset", 1, QueryScopeEnforcementMode.SQL_GUARD,
                    Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF), List.of("reporting.record"),
                    ExchangeDataSourceSecurityPolicyDigest.calculate(version), Set.of(), "first-phase-v1");
            var query = ExchangeQueryVersion.draft(501L, 601L, 1, ExchangeConfigSource.ONLINE, sql,
                    QueryDataScope.TENANT, source.dataSourceId(), version.versionId(), version.contentDigest(), contract,
                    "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}", OUTPUT, 100, 3, 701L, NOW);
            var grants = new ArrayList<CanonicalDataScopeGrant>();
            if (!orgIds.isEmpty()) grants.add(new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null));
            if (self) grants.add(new CanonicalDataScopeGrant(DataScopeType.SELF, null));
            var scopes = new CanonicalDataScopeSet("bi:dataset", grants, orgIds, List.of(), 701L, "b".repeat(64));
            var request = new SqlQueryRequest(appId, tenantId, query, version, Map.of(), Map.of(), scopes,
                    2, maxRows, Duration.ofSeconds(3), new io.saasforge.dataexchange.application.port.SqlResultReadGuard() {
                        public void validateColumns(List<String> names) { }
                        public Map<String, Object> validateAndNormalizeRow(Map<String, Object> row) { return row; }
                    }, activeRevisionId == null ? null : new io.saasforge.dataexchange.application.port.SqlConnectionBinding(context(appId), activeRevisionId, activeBindingDigest),
                    SqlResultDeliveryMode.STREAMING);
            var rows = new ArrayList<Map<String, Object>>();
            new JdbcSqlQueryExecutor(factory, validator, mapper, new PostgresSessionContext()).stream(request, rows::addAll);
            return rows;
        }

        @Override public void close() { factory.close(); cipher.close(); properties.close(); }
    }
}
