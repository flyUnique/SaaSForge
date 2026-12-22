package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.SqlInferredOutputColumn;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcSqlOutputSchemaInfererTest {

    private static final Long TENANT_ID = 41L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final String RESOURCE_POLICY = """
            {
              "statementTimeout": 2500,
              "lockTimeout": 800,
              "fetchSize": 2,
              "schemas": ["reporting"],
              "tables": ["reporting.record_fact"]
            }
            """;

    private final DataSourceConnectionFactory connectionFactory = mock(DataSourceConnectionFactory.class);
    private final SqlSafetyValidator safetyValidator = mock(SqlSafetyValidator.class);
    private final ExchangeDataSourceLease lease = mock(ExchangeDataSourceLease.class);
    private final Connection connection = mock(Connection.class);
    private final Statement transactionStatement = mock(Statement.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final ResultSetMetaData metadata = mock(ResultSetMetaData.class);
    private final JdbcSqlOutputSchemaInferer inferer = new JdbcSqlOutputSchemaInferer(
            connectionFactory,
            safetyValidator,
            new tools.jackson.databind.json.JsonMapper()
    );

    @BeforeEach
    void setUp() throws Exception {
        when(safetyValidator.validate(any())).thenReturn(SqlValidationResult.accepted());
        when(connectionFactory.acquire(any(), any(), any())).thenReturn(lease);
        when(lease.connection()).thenReturn(connection);
        when(lease.executionLimits()).thenReturn(new io.saasforge.dataexchange.application.port.SqlExecutionLimits(30000, 5000, 1000));
        when(connection.createStatement()).thenReturn(transactionStatement);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnCount()).thenReturn(2);
        when(metadata.getColumnLabel(1)).thenReturn("tenant_id");
        when(metadata.getColumnType(1)).thenReturn(Types.BIGINT);
        when(metadata.getColumnTypeName(1)).thenReturn("int8");
        when(metadata.getColumnLabel(2)).thenReturn("gross_amount");
        when(metadata.getColumnType(2)).thenReturn(Types.NUMERIC);
        when(metadata.getColumnTypeName(2)).thenReturn("numeric");
    }

    @Test
    void rejectsUnregisteredBusinessParameterBeforeOpeningMetadataConnection() {
        String sql = "select tenant_id, gross_amount from reporting.record_fact "
                + "where tenant_id = :__tenantId and channel_id = any(:__channelOwnIds)";

        assertThatThrownBy(() -> inferer.infer(new SqlOutputSchemaInferenceRequest(
                APP_ID, sql, QueryDataScope.TENANT, dataSourceVersion(), TENANT_ID)))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_SQL_VALIDATION_FAILED");
        verifyNoInteractions(connectionFactory);
    }

    @Test
    void metadataInferenceAcceptsTrustedAppParameterWithoutExecutingRows() throws Exception {
        String sql = "select tenant_id, gross_amount from reporting.record_fact "
                + "where source_app_id = :__appId and tenant_id = :__tenantId";
        var columns = inferer.infer(new SqlOutputSchemaInferenceRequest(
                APP_ID, sql, QueryDataScope.TENANT, dataSourceVersion(), TENANT_ID));

        assertThat(columns).hasSize(2);
        verify(connection).prepareStatement("select tenant_id, gross_amount from reporting.record_fact "
                + "where source_app_id = ? and tenant_id = ?");
        verify(statement, never()).executeQuery();
    }

    @Test
    void infersColumnsFromPreparedStatementMetadataWithoutExecutingQuery() throws Exception {
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        String sql = "select tenant_id, gross_amount from reporting.record_fact "
                + "where tenant_id = :__tenantId and status = :status";

        List<SqlInferredOutputColumn> columns = inferer.infer(new SqlOutputSchemaInferenceRequest(
                APP_ID,
                sql,
                QueryDataScope.TENANT,
                dataSourceVersion,
                TENANT_ID
        ));

        assertThat(columns).containsExactly(
                new SqlInferredOutputColumn("tenant_id", "INTEGER", false),
                new SqlInferredOutputColumn("gross_amount", "DECIMAL", false)
        );
        verify(connectionFactory).acquire(APP_ID, dataSourceVersion, TENANT_ID);
        verify(connection).setAutoCommit(false);
        verify(connection).setReadOnly(true);
        verify(transactionStatement).execute("SET TRANSACTION READ ONLY");
        verify(transactionStatement).execute("SET LOCAL statement_timeout = 2500");
        verify(transactionStatement).execute("SET LOCAL lock_timeout = 800");
        verify(connection).prepareStatement("select tenant_id, gross_amount from reporting.record_fact "
                + "where tenant_id = ? and status = ?");
        verify(statement).getMetaData();
        verify(statement, never()).executeQuery();
        verify(connection).commit();
    }

    @ParameterizedTest
    @MethodSource("supportedNonNumericTypes")
    void preservesNonNumericMetadataTypesInsteadOfCallingThemAllStrings(int jdbcType, String typeName, String expected) throws Exception {
        when(metadata.getColumnType(2)).thenReturn(jdbcType);
        when(metadata.getColumnTypeName(2)).thenReturn(typeName);

        var columns = inferer.infer(inferenceRequest());

        assertThat(columns.get(1).type()).isEqualTo(expected);
    }

    @Test
    void rejectsUnsupportedMetadataTypesInsteadOfAllowingAStringContract() throws Exception {
        when(metadata.getColumnType(2)).thenReturn(Types.ARRAY);
        when(metadata.getColumnTypeName(2)).thenReturn("_text");
        assertThatThrownBy(() -> inferer.infer(inferenceRequest()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        when(metadata.getColumnType(2)).thenReturn(Types.OTHER);
        when(metadata.getColumnTypeName(2)).thenReturn("point");
        assertThatThrownBy(() -> inferer.infer(inferenceRequest()))
                .isInstanceOf(SqlQueryExecutionException.class)
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
    }

    @Test
    void ordinaryAndPreparedInferenceUseResolvedConnectionLimits() throws Exception {
        when(lease.executionLimits()).thenReturn(
                new io.saasforge.dataexchange.application.port.SqlExecutionLimits(1000, 400, 1));
        inferer.infer(inferenceRequest());
        inferer.inferPrepared(inferenceRequest(), lease);
        verify(transactionStatement, org.mockito.Mockito.times(2)).execute("SET LOCAL statement_timeout = 1000");
        verify(transactionStatement, org.mockito.Mockito.times(2)).execute("SET LOCAL lock_timeout = 400");
        verify(statement, org.mockito.Mockito.times(2)).setQueryTimeout(1);
    }

    private SqlOutputSchemaInferenceRequest inferenceRequest() {
        return new SqlOutputSchemaInferenceRequest(APP_ID,
                "select tenant_id, gross_amount from reporting.record_fact where tenant_id = :__tenantId",
                QueryDataScope.TENANT, dataSourceVersion(), TENANT_ID);
    }

    private static Stream<Arguments> supportedNonNumericTypes() {
        return Stream.of(
                Arguments.of(Types.OTHER, "uuid", "STRING"),
                Arguments.of(Types.OTHER, "inet", "STRING"),
                Arguments.of(Types.OTHER, "json", "JSON"),
                Arguments.of(Types.OTHER, "jsonb", "JSON"),
                Arguments.of(Types.TIME, "time", "TIME"),
                Arguments.of(Types.TIME_WITH_TIMEZONE, "timetz", "TIME"),
                Arguments.of(Types.BINARY, "bytea", "BINARY"),
                Arguments.of(Types.VARBINARY, "bytea", "BINARY"),
                Arguments.of(Types.LONGVARBINARY, "bytea", "BINARY")
        );
    }

    private ExchangeDataSourceVersion dataSourceVersion() {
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
                TenantIsolationMode.SQL_GUARD,
                701L,
                NOW
        );
    }
}
