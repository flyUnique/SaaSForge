package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class JdbcSqlQueryExecutorIntegrationTest {

    private static final Long TENANT_ID = 41L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final String EMPTY_PARAMETER_SCHEMA = """
            {"type":"object","properties":{},"additionalProperties":false}
            """;
    private static final String RESOURCE_POLICY = """
            {
              "statementTimeout": 3000,
              "lockTimeout": 1000,
              "fetchSize": 2,
              "schemas": ["reporting"],
              "tables": ["reporting.record", "reporting.write_probe"],
              "functions": ["current_setting", "reporting.try_write"]
            }
            """;
    private static final String RECORD_OUTPUT_SCHEMA =
            "[{\"name\":\"record_id\",\"type\":\"integer\"}]";
    private static final String TENANT_CONTEXT_OUTPUT_SCHEMA =
            "[{\"name\":\"tenant_context\",\"type\":\"string\"}]";
    private static final String INSERTED_ID_OUTPUT_SCHEMA =
            "[{\"name\":\"inserted_id\",\"type\":\"integer\"}]";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    private Connection reusedPhysicalConnection;

    @BeforeAll
    static void createFixtures() throws Exception {
        try (Connection connection = adminConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("create schema reporting");
            statement.execute("create table reporting.record ("
                    + "id bigint primary key, tenant_id bigint not null, org_id bigint not null, "
                    + "owner_id bigint not null, status text not null, source_app_id bigint not null)");
            statement.execute("insert into reporting.record("
                    + "id, tenant_id, org_id, owner_id, status, source_app_id) values "
                    + "(1, 41, 3, 702, 'ACTIVE', 2), "
                    + "(2, 41, 5, 701, 'ACTIVE', 2), "
                    + "(3, 42, 3, 701, 'ACTIVE', 2), "
                    + "(4, 41, 5, 702, 'ACTIVE', 3)");
            statement.execute("create table reporting.write_probe(id bigint primary key)");
            statement.execute("""
                    create function reporting.try_write() returns bigint
                    language plpgsql
                    as $body$
                    begin
                        insert into reporting.write_probe(id) values (1);
                        return 1;
                    end
                    $body$
                    """);
        }
    }

    private static io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract fixtureContract(ExchangeDataSourceVersion source) {
        boolean policy = source.tenantIsolationMode() == TenantIsolationMode.DATABASE_POLICY;
        return new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1,
                policy ? io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.DATABASE_POLICY
                        : io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD,
                java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("reporting.record"),
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest.calculate(source),
                policy ? PostgresSessionContext.approvedKeys() : java.util.Set.of(),
                policy ? null : "first-phase-v1", null);
    }

    private static CanonicalDataScopeSet allScopes(ExchangeQueryVersion query) {
        return new CanonicalDataScopeSet(query.securityScopeContract().resourceCode(),
                java.util.List.of(new io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant(
                        io.saasforge.security.DataScopeType.ALL, null)), java.util.List.of(), java.util.List.of(), 701L, "b".repeat(64));
    }

    @Test
    void usesTrustedAppForSqlGuardAndRejectsAppParameterOverrides() {
        var dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        var contract = contract(dataSource, QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL));
        var scopes = CanonicalDataScopeSet.resolve(context(List.of(), Set.of(SecurityRoles.SUPER_ADMIN), PrincipalType.SYS_USER), contract);
        var request = scopedRequest(dataSource, contract, scopes, """
                select c.id as record_id from reporting.record c
                where c.tenant_id = :__tenantId and :__allScope = true and c.source_app_id = :__appId order by c.id
                """, 10, RECORD_OUTPUT_SCHEMA);
        var first = new ArrayList<Map<String, Object>>();
        executor().stream(request, first::addAll);
        assertThat(first).extracting(row -> row.get("record_id")).containsExactly(1L, 2L);
        var second = new ArrayList<Map<String, Object>>();
        executor().stream(new SqlQueryRequest(3L, request.tenantId(), request.queryVersion(), dataSource, Map.of(), Map.of(), scopes, 2, 10, request.timeout(), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED), second::addAll);
        assertThat(second).extracting(row -> row.get("record_id")).containsExactly(4L);
        for (boolean user : List.of(true, false)) {
            var spoofed = new SqlQueryRequest(APP_ID, TENANT_ID, request.queryVersion(), dataSource, user ? Map.of("__appId", 3L) : Map.of(), user ? Map.of() : Map.of("__appId", 3L), scopes, 2, 10, request.timeout(), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
            assertThatThrownBy(() -> executor().stream(spoofed, rows -> { }))
                    .hasMessage("EXCHANGE_QUERY_PARAMETER_INVALID");
        }
    }

    @AfterAll
    static void dropFixtures() throws Exception {
        try (Connection connection = adminConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("drop schema reporting cascade");
        }
    }

    @AfterEach
    void closeReusedPhysicalConnection() throws Exception {
        if (reusedPhysicalConnection != null) {
            reusedPhysicalConnection.close();
            reusedPhysicalConnection = null;
        }
    }

    @Test
    void databasePolicyBindsTransactionLocalTenantContext() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);
        List<List<Map<String, Object>>> batches = new ArrayList<>();
        executor().stream(request(
                dataSource,
                "select current_setting('app.tenant_id') as tenant_context",
                10,
                TENANT_CONTEXT_OUTPUT_SCHEMA
        ), batches::add);

        assertThat(batches).hasSize(1);
        assertThat(batches.getFirst()).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("tenant_context", "41"));
    }

    @Test
    void transactionLocalSessionContextDoesNotLeakWhenPhysicalConnectionIsReused() throws Exception {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);
        QuerySecurityScopeContract contract = contract(
                dataSource,
                QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.ALL)
        );
        CanonicalDataScopeSet scopes = CanonicalDataScopeSet.resolve(
                context(List.of(), Set.of(SecurityRoles.SUPER_ADMIN), PrincipalType.SYS_USER),
                contract
        );
        reusedPhysicalConnection = adminConnection();
        JdbcSqlQueryExecutor executor = executor(
                new ReusedPhysicalConnectionFactory(reusedPhysicalConnection)
        );

        executor.stream(scopedRequest(
                dataSource,
                contract,
                scopes,
                "select current_setting('app.tenant_id') as tenant_context",
                10,
                TENANT_CONTEXT_OUTPUT_SCHEMA
        ), rows -> { });
        assertThat(transactionLocalSessionContextIsUnset(reusedPhysicalConnection)).isTrue();
        reusedPhysicalConnection.rollback();

        assertThatThrownBy(() -> executor.stream(scopedRequest(
                dataSource,
                contract,
                scopes,
                "select reporting.try_write() as inserted_id",
                10,
                INSERTED_ID_OUTPUT_SCHEMA
        ), rows -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        assertThat(transactionLocalSessionContextIsUnset(reusedPhysicalConnection)).isTrue();
        reusedPhysicalConnection.rollback();
    }

    @Test
    void readOnlyTransactionRefusesActualWriteAttemptFromAllowedSelectFunction() throws Exception {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);

        assertThatThrownBy(() -> executor().stream(request(
                dataSource,
                "select reporting.try_write() as inserted_id",
                10,
                INSERTED_ID_OUTPUT_SCHEMA
        ), rows -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        assertThat(queryLong("select count(*) from reporting.write_probe")).isZero();
    }

    @Test
    void authorizedSqlGuardQueryStreamsOnlyBoundTenantRows() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        List<List<Map<String, Object>>> batches = new ArrayList<>();
        executor().stream(request(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and :__allScope=true order by c.id",
                10,
                RECORD_OUTPUT_SCHEMA
        ), batches::add);

        assertThat(batches).hasSize(2);
        assertThat(batches.stream().flatMap(List::stream).toList())
                .extracting(row -> row.get("record_id"))
                .containsExactly(1L, 2L, 4L);
    }

    @Test
    void sqlGuardCombinesDepartmentAndSelfGrantsWithOrAndStillIsolatesTenant() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        QuerySecurityScopeContract contract = contract(
                dataSource,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF)
        );
        CanonicalDataScopeSet scopes = CanonicalDataScopeSet.resolve(
                context(List.of(
                        new SecurityDataScope("record:record", DataScopeType.DEPARTMENT, null),
                        new SecurityDataScope("record:record", DataScopeType.SELF, null)
                ), Set.of(), PrincipalType.SYS_USER),
                contract
        );
        List<List<Map<String, Object>>> batches = new ArrayList<>();

        executor().stream(scopedRequest(
                dataSource,
                contract,
                scopes,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId "
                        + "and (c.org_id=any(:__orgIds) or c.owner_id=:__principalId) "
                        + "order by c.id",
                10,
                RECORD_OUTPUT_SCHEMA
        ), batches::add);

        assertThat(batches).hasSize(1);
        assertThat(batches.getFirst())
                .extracting(row -> row.get("record_id"))
                .containsExactly(1L, 2L);
    }

    @Test
    void sqlGuardUsesOnlyGrantedBranchesOfSupportedScopeUnion() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        QuerySecurityScopeContract contract = contract(
                dataSource,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF)
        );
        Map<DataScopeType, List<Long>> expectedIds = Map.of(
                DataScopeType.SELF, List.of(2L),
                DataScopeType.DEPARTMENT, List.of(1L)
        );
        for (DataScopeType grantedType : List.of(DataScopeType.SELF, DataScopeType.DEPARTMENT)) {
            CanonicalDataScopeSet scopes = CanonicalDataScopeSet.resolve(
                    context(List.of(new SecurityDataScope("record:record", grantedType, null)),
                            Set.of(), PrincipalType.SYS_USER),
                    contract
            );
            List<Map<String, Object>> rows = new ArrayList<>();

            executor().stream(scopedRequest(
                    dataSource, contract, scopes,
                    "select c.id as record_id from reporting.record c "
                            + "where c.tenant_id=:__tenantId "
                            + "and (c.org_id=any(:__orgIds) or c.owner_id=:__principalId) "
                            + "order by c.id",
                    10, RECORD_OUTPUT_SCHEMA
            ), rows::addAll);

            assertThat(rows).extracting(row -> row.get("record_id"))
                    .as("only %s is granted", grantedType)
                    .containsExactlyElementsOf(expectedIds.get(grantedType));
        }
    }

    @Test
    void allAndTrustedSuperAdminFallbackRemainTenantBoundInDatabasePolicySession() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);
        QuerySecurityScopeContract contract = contract(
                dataSource,
                QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.ALL)
        );
        CanonicalDataScopeSet scopes = CanonicalDataScopeSet.resolve(
                context(List.of(), Set.of(SecurityRoles.SUPER_ADMIN), PrincipalType.SYS_USER),
                contract
        );
        List<List<Map<String, Object>>> batches = new ArrayList<>();

        executor().stream(scopedRequest(
                dataSource,
                contract,
                scopes,
                "select current_setting('app.tenant_id') as tenant_context, "
                        + "current_setting('app.data_scope_grants') as grants_context",
                10,
                "[{\"name\":\"tenant_context\",\"type\":\"string\"},"
                        + "{\"name\":\"grants_context\",\"type\":\"string\"}]"
        ), batches::add);

        assertThat(scopes.grants()).singleElement().satisfies(grant -> {
            assertThat(grant.scopeType()).isEqualTo(DataScopeType.ALL);
            assertThat(grant.bindingId()).isNull();
        });
        assertThat(batches.getFirst()).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("tenant_context", "41");
            assertThat(row).containsEntry(
                    "grants_context",
                    "[{\"bindingId\":null,\"scopeType\":\"ALL\"}]"
            );
        });
    }

    @Test
    void realResultOverflowDeliversZeroConsumerOutput() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        List<List<Map<String, Object>>> batches = new ArrayList<>();

        assertThatThrownBy(() -> executor().stream(request(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and :__allScope=true order by c.id",
                1,
                RECORD_OUTPUT_SCHEMA
        ), batches::add))
                .isInstanceOf(ExportRowLimitExceededException.class)
                .hasMessage("EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED");
        assertThat(batches).isEmpty();
    }

    @Test
    void invalidPublishedOutputContractsDeliverNoConsumerOutput() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);

        assertInvalidOutputContract(
                dataSource,
                "select c.id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and :__allScope=true order by c.id",
                RECORD_OUTPUT_SCHEMA
        );
        assertInvalidOutputContract(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and :__allScope=true order by c.id",
                "[{\"name\":\"sensitive_value\",\"type\":\"integer\"}]"
        );
        assertInvalidOutputContract(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and :__allScope=true order by c.id",
                "{}"
        );
    }

    private JdbcSqlQueryExecutor executor() {
        return executor(new DriverManagerConnectionFactory());
    }

    private JdbcSqlQueryExecutor executor(DataSourceConnectionFactory connectionFactory) {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        return new JdbcSqlQueryExecutor(
                connectionFactory,
                new JdbcSqlSafetyValidator(objectMapper),
                objectMapper,
                new JdbcDataScopeBinder(
                        new PostgresSessionContext(),
                        objectMapper,
                        DataScopeGuardProfileRegistry.firstPhase()
                )
        );
    }

    private SqlQueryRequest scopedRequest(
            ExchangeDataSourceVersion dataSource,
            QuerySecurityScopeContract contract,
            CanonicalDataScopeSet scopes,
            String sql,
            int maxRows,
            String outputSchemaJson
    ) {
        ExchangeQueryVersion query = ExchangeQueryVersion.draft(
                501L,
                601L,
                1,
                ExchangeConfigSource.ONLINE,
                sql,
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSource.versionId(),
                dataSource.contentDigest(),
                contract,
                EMPTY_PARAMETER_SCHEMA,
                outputSchemaJson,
                100,
                3,
                701L,
                NOW
        );
        return new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of(), Map.of(), scopes, 2, maxRows, Duration.ofSeconds(3), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
    }

    private SqlQueryRequest request(
            ExchangeDataSourceVersion dataSource,
            String sql,
            int maxRows,
            String outputSchemaJson
    ) {
        ExchangeQueryVersion query = ExchangeQueryVersion.draft(301L, 401L, 1, ExchangeConfigSource.ONLINE, sql, QueryDataScope.TENANT, dataSource.dataSourceId(), dataSource.versionId(), dataSource.contentDigest(), fixtureContract(dataSource), EMPTY_PARAMETER_SCHEMA, outputSchemaJson, 100, 3, 701L, NOW);
        return new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of(), Map.of(), allScopes(query), 2, maxRows, Duration.ofSeconds(3), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
    }

    private void assertInvalidOutputContract(
            ExchangeDataSourceVersion dataSource,
            String sql,
            String outputSchemaJson
    ) {
        List<List<Map<String, Object>>> batches = new ArrayList<>();

        assertThatThrownBy(() -> executor().stream(
                request(dataSource, sql, 10, outputSchemaJson),
                batches::add
        ))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
        assertThat(batches).isEmpty();
    }

    private ExchangeDataSourceVersion dataSourceVersion(TenantIsolationMode isolationMode) {
        return ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.integration-postgres",
                "{}",
                RESOURCE_POLICY,
                isolationMode,
                701L,
                NOW
        );
    }

    private QuerySecurityScopeContract contract(
            ExchangeDataSourceVersion dataSource,
            QueryScopeEnforcementMode mode,
            Set<DataScopeType> types
    ) {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                mode,
                types,
                List.of("reporting.record"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(dataSource),
                mode == QueryScopeEnforcementMode.DATABASE_POLICY
                        ? Set.of(
                                "app.tenant_id",
                                "app.principal_id",
                                "app.org_ids",
                                "app.position_ids",
                                "app.data_scope_grants"
                        )
                        : Set.of(),
                mode == QueryScopeEnforcementMode.SQL_GUARD ? "first-phase-v1" : null
        );
    }

    private SecurityContext context(
            List<SecurityDataScope> scopes,
            Set<String> roles,
            PrincipalType principalType
    ) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-41", "INTERNAL", "Tenant 41", 1L),
                new AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(principalType, 701L, "Principal", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                roles,
                Set.of(),
                scopes,
                null,
                Set.of(3L),
                Set.of(11L),
                "11111111111111111111111111111111"
        );
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
    }

    private static long queryLong(String sql) throws SQLException {
        try (Connection connection = adminConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }

    private static boolean transactionLocalSessionContextIsUnset(Connection connection)
            throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("""
                     select nullif(current_setting('app.tenant_id', true), '') is null
                        and nullif(current_setting('app.principal_id', true), '') is null
                        and nullif(current_setting('app.org_ids', true), '') is null
                        and nullif(current_setting('app.position_ids', true), '') is null
                        and nullif(current_setting('app.data_scope_grants', true), '') is null
                     """)) {
            resultSet.next();
            return resultSet.getBoolean(1);
        }
    }

    private record ReusedPhysicalConnectionFactory(Connection connection)
            implements DataSourceConnectionFactory {

        @Override
        public ExchangeDataSourceLease acquire(Long appId, ExchangeDataSourceVersion version, Long tenantId) {
            return new ExchangeDataSourceLease() {
                    public io.saasforge.dataexchange.application.port.SqlExecutionLimits executionLimits() {
                        return new io.saasforge.dataexchange.application.port.SqlExecutionLimits(30000, 5000, 1000);
                    }
                @Override
                public Connection connection() {
                    return connection;
                }

                @Override
                public void close() {
                    // Pool-style lease release: the physical connection remains open for reuse.
                }
            };
        }

        @Override
        public void evict(Long versionId) {
        }

        @Override
        public void close() {
        }
    }

    private static final class DriverManagerConnectionFactory implements DataSourceConnectionFactory {

        @Override
        public ExchangeDataSourceLease acquire(Long appId, ExchangeDataSourceVersion version, Long tenantId) {
            try {
                Connection connection = adminConnection();
                return new ExchangeDataSourceLease() {
                    public io.saasforge.dataexchange.application.port.SqlExecutionLimits executionLimits() {
                        return new io.saasforge.dataexchange.application.port.SqlExecutionLimits(30000, 5000, 1000);
                    }
                    @Override
                    public Connection connection() {
                        return connection;
                    }

                    @Override
                    public void close() {
                        try {
                            connection.close();
                        } catch (SQLException exception) {
                            throw new IllegalStateException("Failed to close test connection", exception);
                        }
                    }
                };
            } catch (SQLException exception) {
                throw new IllegalStateException("Failed to acquire test connection", exception);
            }
        }

        @Override
        public void evict(Long versionId) {
        }

        @Override
        public void close() {
        }
    }
}
