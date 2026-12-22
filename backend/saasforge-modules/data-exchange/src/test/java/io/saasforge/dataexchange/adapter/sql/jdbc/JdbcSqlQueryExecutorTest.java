package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.SqlConnectionBinding;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.query.PublishedQueryColumn;
import io.saasforge.dataexchange.application.query.PublishedQueryResult;
import io.saasforge.dataexchange.application.query.PublishedQueryResultException;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcSqlQueryExecutorTest {

    private static final Long TENANT_ID = 41L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final String PARAMETER_SCHEMA = """
            {
              "type": "object",
              "properties": {"status": {"type": "string"}},
              "required": ["status"],
              "additionalProperties": false
            }
            """;
    private static final String RESOURCE_POLICY = """
            {
              "statementTimeout": 2500,
              "lockTimeout": 800,
              "fetchSize": 2,
              "schemas": ["reporting"],
              "tables": ["reporting.record"],
              "functions": ["count"]
            }
            """;
    private static final String RECORD_OUTPUT_SCHEMA = """
            [{"name":"record_id","type":"integer"}]
            """;

    private final DataSourceConnectionFactory connectionFactory = mock(DataSourceConnectionFactory.class);
    private final SqlSafetyValidator safetyValidator = mock(SqlSafetyValidator.class);
    private final ExchangeDataSourceLease lease = mock(ExchangeDataSourceLease.class);
    private final Connection connection = mock(Connection.class);
    private final Statement transactionStatement = mock(Statement.class);
    private final PreparedStatement tenantStatement = mock(PreparedStatement.class);
    private final PreparedStatement queryStatement = mock(PreparedStatement.class);
    private final ResultSet resultSet = mock(ResultSet.class);
    private final ResultSetMetaData metadata = mock(ResultSetMetaData.class);
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    private final JdbcSqlQueryExecutor executor = new JdbcSqlQueryExecutor(
            connectionFactory,
            safetyValidator,
            objectMapper,
            new JdbcDataScopeBinder(
                    new PostgresSessionContext(),
                    objectMapper,
                    DataScopeGuardProfileRegistry.firstPhase()
            )
    );

    @BeforeEach
    void setUp() throws Exception {
        when(safetyValidator.validate(any())).thenReturn(SqlValidationResult.accepted());
        when(connectionFactory.acquire(any(), any(), any())).thenReturn(lease);
        when(lease.connection()).thenReturn(connection);
        when(lease.executionLimits()).thenReturn(new io.saasforge.dataexchange.application.port.SqlExecutionLimits(30000, 5000, 1000));
        when(connection.createStatement()).thenReturn(transactionStatement);
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            return sql.contains("set_config") ? tenantStatement : queryStatement;
        });
        when(queryStatement.executeQuery()).thenReturn(resultSet);
        when(resultSet.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnCount()).thenReturn(1);
        when(metadata.getColumnLabel(1)).thenReturn("record_id");
        when(metadata.getColumnType(1)).thenReturn(Types.BIGINT);
        when(metadata.getColumnTypeName(1)).thenReturn("int8");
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
    void streamingExportDeliversEachValidatedBatchBeforeReadingTheWholeResult() throws Exception {
        AtomicInteger cursor = new AtomicInteger();
        when(resultSet.next()).thenAnswer(invocation -> cursor.incrementAndGet() <= 5);
        when(resultSet.getObject(1)).thenAnswer(invocation -> (long) cursor.get());
        var base = request(TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"), Map.of(), 2, 5);
        var guard = new io.saasforge.dataexchange.application.port.SqlResultReadGuard() {
            public void validateColumns(List<String> columns) {
                assertThat(columns).containsExactly("record_id");
            }
            public Map<String, Object> validateAndNormalizeRow(Map<String, Object> row) {
                return row;
            }
        };
        var request = new SqlQueryRequest(base.appId(), base.tenantId(), base.queryVersion(),
                base.dataSourceVersion(), base.userParameters(), base.systemParameters(), base.dataScopes(),
                base.fetchSize(), base.maxRows(), base.timeout(), guard, null,
                io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.STREAMING);
        List<List<Map<String, Object>>> batches = new ArrayList<>();
        executor.stream(request, batch -> {
            if (batches.isEmpty()) assertThat(cursor).hasValue(2);
            batches.add(batch);
        });
        assertThat(batches).extracting(List::size).containsExactly(2, 2, 1);
        assertThat(batches.getLast().getFirst()).containsEntry("record_id", 5L);
        verify(connection).commit();
    }

    @Test
    void streamingExportRollsBackWhenALaterRowFailsTheDeclaredOutputGuard() throws Exception {
        rows(5);
        var base = request(TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"), Map.of(), 2, 5);
        var guard = new io.saasforge.dataexchange.application.port.SqlResultReadGuard() {
            public void validateColumns(List<String> columns) { }
            public Map<String, Object> validateAndNormalizeRow(Map<String, Object> row) {
                if (row.get("record_id").equals(3L)) {
                    return PublishedQueryResult.bounded(List.of(new PublishedQueryColumn("record_id", "integer", false)),
                            List.of(Map.of("not_declared", 3L))).rows().getFirst();
                }
                return row;
            }
        };
        var request = new SqlQueryRequest(base.appId(), base.tenantId(), base.queryVersion(),
                base.dataSourceVersion(), base.userParameters(), base.systemParameters(), base.dataScopes(),
                base.fetchSize(), base.maxRows(), base.timeout(), guard, null,
                io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.STREAMING);
        List<List<Map<String, Object>>> temporaryBatches = new ArrayList<>();
        assertThatThrownBy(() -> executor.stream(request, temporaryBatches::add))
                .isInstanceOf(PublishedQueryResultException.class);
        assertThat(temporaryBatches).hasSize(1);
        assertThat(temporaryBatches.getFirst()).hasSize(2);
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test
    void fixedConfigurationUsesBoundFactoryAndNeverFallsBack() throws Exception {
        var boundFactory = mock(BoundDataSourceConnectionFactory.class);
        var context = new SecurityContext(new TenantContext(TENANT_ID, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(APP_ID, "app", "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "User", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
        var base = request(TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"), Map.of(), 2, 5);
        var boundRequest = new SqlQueryRequest(base.appId(), base.tenantId(), base.queryVersion(), base.dataSourceVersion(), base.userParameters(), base.systemParameters(), base.dataScopes(), base.fetchSize(), base.maxRows(), base.timeout(), base.resultReadGuard(), new SqlConnectionBinding(context, 311L, "a".repeat(64)), io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
        when(boundFactory.openBound(context, base.dataSourceVersion().versionId(), 311L)).thenReturn(lease);
        rows(1);
        new JdbcSqlQueryExecutor(connectionFactory, boundFactory, safetyValidator, objectMapper,
                new JdbcDataScopeBinder(new PostgresSessionContext(), objectMapper,
                        DataScopeGuardProfileRegistry.firstPhase())).stream(boundRequest, batch ->
                assertThat(batch).hasSize(1));
        verify(boundFactory).openBound(context, base.dataSourceVersion().versionId(), 311L);
        verify(connectionFactory, never()).acquire(any(), any(), any());
        assertThatThrownBy(() -> executor.stream(boundRequest, batch -> { }))
                .hasMessage("QUERY_VERSION_BINDING_UNAVAILABLE");
        verify(connectionFactory, never()).acquire(any(), any(), any());
        assertThat(boundRequest.toString()).doesNotContain("SecurityContext", "701", "status");
    }

    @Test
    void validatesUserParameterSchemaBeforeAcquiringConnection() {
        SqlQueryRequest request = request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", 7),
                Map.of(),
                2,
                5
        );

        assertThatThrownBy(() -> executor.stream(request, rows -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_PARAMETER_INVALID");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void rejectsUserCollisionWithReservedSystemParameterBeforeAcquiringConnection() {
        SqlQueryRequest request = request(
                TenantIsolationMode.SQL_GUARD,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and c.status=:status",
                Map.of("status", "ACTIVE", "__tenantId", 999L),
                Map.of(),
                2,
                5
        );

        assertThatThrownBy(() -> executor.stream(request, rows -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_PARAMETER_INVALID");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void bindsDatabasePolicyTenantConfiguresReadOnlyTransactionAndStreamsBoundedBatches()
            throws Exception {
        rows(3);
        List<List<Map<String, Object>>> batches = new ArrayList<>();
        SqlQueryRequest request = request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                9,
                5
        );

        executor.stream(request, batches::add);

        assertThat(batches).hasSize(2);
        assertThat(batches).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(2));
        assertThat(batches.getFirst().getFirst()).containsEntry("record_id", 1L);
        verify(connectionFactory).acquire(APP_ID, request.dataSourceVersion(), TENANT_ID);
        verify(connection).setAutoCommit(false);
        verify(connection).setReadOnly(true);
        verify(transactionStatement).execute("SET TRANSACTION READ ONLY");
        verify(transactionStatement).execute("SET LOCAL statement_timeout = 2000");
        verify(transactionStatement).execute("SET LOCAL lock_timeout = 800");
        verify(tenantStatement).setString(1, "41");
        verify(tenantStatement, org.mockito.Mockito.times(5)).execute();
        verify(queryStatement).setObject(1, "ACTIVE");
        verify(queryStatement).setFetchSize(2);
        verify(queryStatement).setMaxRows(6);
        verify(connection).commit();
        verify(resultSet).close();
        verify(queryStatement).close();
        verify(lease).close();
    }

    @Test
    void bindsRepeatedTrustedAndUserParametersInSqlOrder() throws Exception {
        rows(1);
        SqlQueryRequest request = request(
                TenantIsolationMode.SQL_GUARD,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and c.status=:status "
                        + "and :__tenantId=c.tenant_id",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        );

        executor.stream(request, rows -> { });

        verify(queryStatement).setObject(1, TENANT_ID);
        verify(queryStatement).setObject(2, "ACTIVE");
        verify(queryStatement).setObject(3, TENANT_ID);
        verify(tenantStatement, never()).execute();
    }

    @Test
    void scopedSqlGuardBindsOnlyServerConstructedTypedScopeValues() throws Exception {
        rows(1);
        java.sql.Array orgArray = mock(java.sql.Array.class);
        when(connection.createArrayOf("bigint", new Object[]{3L, 4L})).thenReturn(orgArray);
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        QuerySecurityScopeContract contract = sqlGuardContract(dataSource);
        ExchangeQueryVersion query = queryVersion(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId "
                        + "and (c.org_id=any(:__orgIds) or c.owner_id=:__principalId)",
                RECORD_OUTPUT_SCHEMA,
                contract
        );
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of("status", "ACTIVE"), Map.of(), scopes(), 2, 5, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);

        executor.stream(request, ignored -> { });

        verify(queryStatement).setObject(1, TENANT_ID);
        verify(queryStatement).setArray(2, orgArray);
        verify(queryStatement).setObject(3, 701L);
        verify(tenantStatement, never()).execute();
    }

    @Test
    void defaultScopeProfileRejectsUndeclaredBusinessParameterBeforeAcquiringConnection() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF), List.of("reporting.record"),
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest
                        .calculate(dataSource),
                Set.of(), "first-phase-v1"
        );
        ExchangeQueryVersion query = queryVersion(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId "
                        + "and (c.org_id=any(:__orgIds) or c.owner_id=:__principalId) "
                        + "and :__channelOwnIds is not null",
                RECORD_OUTPUT_SCHEMA,
                contract
        );
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of("status", "ACTIVE"), Map.of(), new CanonicalDataScopeSet("record:record", List.of(
                        new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null),
                        new CanonicalDataScopeGrant(DataScopeType.SELF, null)
                ), List.of(3L), List.of(), 701L, "b".repeat(64)), 2, 5, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);

        assertThatThrownBy(() -> executor.stream(request, ignored -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_PARAMETER_INVALID");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void rejectsClientSuppliedSecurityParametersBeforeAcquiringConnection() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.SQL_GUARD);
        QuerySecurityScopeContract contract = sqlGuardContract(dataSource);
        ExchangeQueryVersion query = queryVersion(
                dataSource,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and c.org_id=any(:__orgIds)",
                RECORD_OUTPUT_SCHEMA,
                contract
        );
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of("status", "ACTIVE", "__orgIds", List.of(999L)), Map.of(), scopes(), 2, 5, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);

        assertThatThrownBy(() -> executor.stream(request, ignored -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_PARAMETER_INVALID");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void rowOverflowThrowsDedicatedErrorAndDeliversZeroBatches() throws Exception {
        rows(3);
        AtomicInteger delivered = new AtomicInteger();
        SqlQueryRequest request = request(
                TenantIsolationMode.SQL_GUARD,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                2
        );

        assertThatThrownBy(() -> executor.stream(request, rows -> delivered.incrementAndGet()))
                .isInstanceOf(ExportRowLimitExceededException.class)
                .hasMessage("EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED");
        assertThat(delivered).hasValue(0);
        verify(connection).rollback();
        verify(lease).close();
    }

    @Test
    void boundedReadGuardRejectsOversizedCellBeforeItIsRetainedOrAnotherRowIsRead() throws Exception {
        when(metadata.getColumnLabel(1)).thenReturn("value");
        when(metadata.getColumnType(1)).thenReturn(Types.VARCHAR);
        when(metadata.getColumnTypeName(1)).thenReturn("varchar");
        when(resultSet.next()).thenReturn(true, true);
        when(resultSet.getObject(1)).thenReturn("x".repeat(4_097));
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);
        ExchangeQueryVersion query = queryVersion(
                dataSource,
                "select c.name as value from reporting.record c where c.status=:status",
                "[{\"name\":\"value\",\"type\":\"string\"}]"
        );
        PublishedQueryResult.Buffer buffer = PublishedQueryResult.buffer(
                List.of(new PublishedQueryColumn("value", "string", false))
        );
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, query, dataSource, Map.of("status", "ACTIVE"), Map.of(), allScopes(query), 2, 5, Duration.ofSeconds(2), buffer, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
        AtomicInteger delivered = new AtomicInteger();

        assertThatThrownBy(() -> executor.stream(request, rows -> delivered.incrementAndGet()))
                .isInstanceOf(PublishedQueryResultException.class)
                .hasMessage("published query string value exceeds 4096 characters")
                .extracting(exception -> ((PublishedQueryResultException) exception).code())
                .isEqualTo("PUBLISHED_QUERY_RESULT_STRING_LIMIT_EXCEEDED");
        assertThat(delivered).hasValue(0);
        verify(resultSet, times(1)).next();
        verify(connection).rollback();
    }

    @Test
    void exactBoundedResultConsumerFailureIsPreservedAfterRowsAreFullyBuffered() throws Exception {
        rows(1);

        assertThatThrownBy(() -> executor.stream(request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        ), ignored -> {
            PublishedQueryResult.bounded(
                    List.of(new PublishedQueryColumn("value", "string", false)),
                    List.of(Map.of("value", "x".repeat(4_097)))
            );
        })).isInstanceOf(PublishedQueryResultException.class)
                .hasMessage("published query string value exceeds 4096 characters");
    }

    @Test
    void unrelatedLegacyConsumerIllegalArgumentIsSanitized() throws Exception {
        rows(1);

        assertThatThrownBy(() -> executor.stream(request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        ), ignored -> {
            throw new IllegalArgumentException("consumer-secret-detail");
        })).isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED")
                .hasMessageNotContaining("consumer-secret-detail");
    }

    @Test
    void timeoutCancelsAndClosesResourcesWithoutConsumerOutput() throws Exception {
        when(queryStatement.executeQuery()).thenThrow(new SQLTimeoutException("contains unsafe detail"));
        AtomicInteger delivered = new AtomicInteger();
        SqlQueryRequest request = request(
                TenantIsolationMode.SQL_GUARD,
                "select c.id as record_id from reporting.record c "
                        + "where c.tenant_id=:__tenantId and c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        );

        assertThatThrownBy(() -> executor.stream(request, rows -> delivered.incrementAndGet()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_TIMEOUT")
                .hasMessageNotContaining("unsafe detail");
        assertThat(delivered).hasValue(0);
        var order = inOrder(queryStatement, connection, lease);
        order.verify(queryStatement).cancel();
        order.verify(queryStatement).close();
        order.verify(connection).rollback();
        order.verify(lease).close();
    }

    @Test
    void rejectsMismatchedExactDataSourceVersionBeforeAcquisition() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.TENANT_DEDICATED);
        ExchangeQueryVersion query = queryVersion(
                dataSource,
                "select c.id as record_id from reporting.record c where c.status=:status"
        );
        ExchangeDataSourceVersion otherVersion = ExchangeDataSourceVersion.draft(
                202L,
                dataSource.dataSourceId(),
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                "{}",
                RESOURCE_POLICY,
                TenantIsolationMode.TENANT_DEDICATED,
                701L,
                NOW
        );
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, query, otherVersion, Map.of("status", "ACTIVE"), Map.of(), allScopes(query), 2, 5, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);

        assertThatThrownBy(() -> executor.stream(request, rows -> { }))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_DATA_SOURCE_VERSION_MISMATCH");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void queryRequestToStringNeverExposesSqlOrParameterValues() {
        SqlQueryRequest request = request(
                TenantIsolationMode.DATABASE_POLICY,
                "select 'sql-secret-marker' as value from reporting.record c "
                        + "where c.status=:status",
                Map.of("status", "parameter-secret-marker"),
                Map.of(),
                2,
                5
        );

        assertThat(request.toString())
                .doesNotContain("select", "sql-secret-marker", "parameter-secret-marker", "41")
                .contains("tenantBound=true", "queryVersionId=301", "dataSourceVersionId=201");
    }

    @Test
    void rejectsEmptyOutputSchemaBeforeAcquiringConnectionOrCallingConsumer() {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(TenantIsolationMode.DATABASE_POLICY);
        SqlQueryRequest request = new SqlQueryRequest(APP_ID, TENANT_ID, queryVersion(
                        dataSource,
                        "select c.id as record_id from reporting.record c where c.status=:status",
                        "{}"
                ), dataSource, Map.of("status", "ACTIVE"), Map.of(), allScopes(queryVersion(
                        dataSource,
                        "select c.id as record_id from reporting.record c where c.status=:status",
                        "{}"
                )), 2, 5, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
        AtomicInteger delivered = new AtomicInteger();

        assertThatThrownBy(() -> executor.stream(request, rows -> delivered.incrementAndGet()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
        assertThat(delivered).hasValue(0);
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void rejectsUnexpectedRuntimeColumnLabelWithZeroConsumerOutput() throws Exception {
        rows(1);
        when(metadata.getColumnLabel(1)).thenReturn("sensitive_value");
        AtomicInteger delivered = new AtomicInteger();

        assertThatThrownBy(() -> executor.stream(request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        ), rows -> delivered.incrementAndGet()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        assertThat(delivered).hasValue(0);
        verify(connection).rollback();
    }

    @Test
    void rejectsUnexpectedRuntimeColumnTypeWithZeroConsumerOutput() throws Exception {
        rows(1);
        when(metadata.getColumnType(1)).thenReturn(Types.VARCHAR);
        when(metadata.getColumnTypeName(1)).thenReturn("varchar");
        AtomicInteger delivered = new AtomicInteger();

        assertThatThrownBy(() -> executor.stream(request(
                TenantIsolationMode.DATABASE_POLICY,
                "select c.id as record_id from reporting.record c where c.status=:status",
                Map.of("status", "ACTIVE"),
                Map.of(),
                2,
                5
        ), rows -> delivered.incrementAndGet()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        assertThat(delivered).hasValue(0);
        verify(connection).rollback();
    }

    private SqlQueryRequest request(
            TenantIsolationMode isolationMode,
            String sql,
            Map<String, Object> userParameters,
            Map<String, Object> systemParameters,
            int fetchSize,
            int maxRows
    ) {
        ExchangeDataSourceVersion dataSource = dataSourceVersion(isolationMode);
        return new SqlQueryRequest(APP_ID, TENANT_ID, queryVersion(dataSource, sql), dataSource, userParameters, systemParameters, allScopes(queryVersion(dataSource, sql)), fetchSize, maxRows, Duration.ofSeconds(2), null, null, io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED);
    }

    private ExchangeDataSourceVersion dataSourceVersion(TenantIsolationMode isolationMode) {
        return ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                "{}",
                RESOURCE_POLICY,
                isolationMode,
                701L,
                NOW
        );
    }

    private ExchangeQueryVersion queryVersion(ExchangeDataSourceVersion dataSource, String sql) {
        return queryVersion(dataSource, sql, RECORD_OUTPUT_SCHEMA);
    }

    private ExchangeQueryVersion queryVersion(
            ExchangeDataSourceVersion dataSource,
            String sql,
            String outputSchemaJson
    ) {
        return ExchangeQueryVersion.draft(301L, 401L, 1, ExchangeConfigSource.ONLINE, sql, QueryDataScope.TENANT, dataSource.dataSourceId(), dataSource.versionId(), dataSource.contentDigest(), fixtureContract(dataSource), PARAMETER_SCHEMA, outputSchemaJson, 100, 3, 701L, NOW);
    }

    private ExchangeQueryVersion queryVersion(
            ExchangeDataSourceVersion dataSource,
            String sql,
            String outputSchemaJson,
            QuerySecurityScopeContract contract
    ) {
        return ExchangeQueryVersion.draft(
                301L,
                401L,
                1,
                ExchangeConfigSource.ONLINE,
                sql,
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSource.versionId(),
                dataSource.contentDigest(),
                contract,
                PARAMETER_SCHEMA,
                outputSchemaJson,
                100,
                3,
                701L,
                NOW
        );
    }

    private QuerySecurityScopeContract sqlGuardContract(ExchangeDataSourceVersion dataSource) {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF),
                List.of("reporting.record"),
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest
                        .calculate(dataSource),
                Set.of(),
                "first-phase-v1"
        );
    }

    private CanonicalDataScopeSet scopes() {
        return new CanonicalDataScopeSet(
                "record:record",
                List.of(
                        new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null),
                        new CanonicalDataScopeGrant(DataScopeType.SELF, null)
                ),
                List.of(3L, 4L),
                List.of(11L, 12L),
                701L,
                "b".repeat(64)
        );
    }

    private void rows(int count) throws Exception {
        AtomicInteger row = new AtomicInteger();
        when(resultSet.next()).thenAnswer(invocation -> row.incrementAndGet() <= count);
        when(resultSet.getObject(1)).thenAnswer(invocation -> (long) row.get());
    }
}
