package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategies;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.BoundSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.SqlInferredOutputColumn;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.SecurityContext;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class JdbcSqlOutputSchemaInferer
        implements SqlOutputSchemaInferer, BoundSqlOutputSchemaInferer, PreparedSqlOutputSchemaInferer {

    private static final String SQL_INVALID = "EXCHANGE_SQL_VALIDATION_FAILED";
    private static final String EXECUTION_FAILED = "EXCHANGE_QUERY_EXECUTION_FAILED";
    private static final int POSTGRES_IDENTIFIER_LIMIT = 63;
    private static final Set<String> SECURITY_PARAMETERS = Set.of(
            "__appId",
            "__tenantId",
            "__principalId",
            "__allScope",
            "__orgIds",
            "__positionIds"
    );

    private final DataSourceConnectionFactory connectionFactory;
    private final BoundDataSourceConnectionFactory boundConnectionFactory;
    private final SqlSafetyValidator safetyValidator;
    private final ObjectMapper objectMapper;

    public JdbcSqlOutputSchemaInferer(
            DataSourceConnectionFactory connectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper
    ) {
        this(connectionFactory, null, safetyValidator, objectMapper);
    }

    public JdbcSqlOutputSchemaInferer(
            DataSourceConnectionFactory connectionFactory,
            BoundDataSourceConnectionFactory boundConnectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper
    ) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory");
        this.boundConnectionFactory = boundConnectionFactory;
        this.safetyValidator = Objects.requireNonNull(safetyValidator, "safetyValidator");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public List<SqlInferredOutputColumn> infer(SqlOutputSchemaInferenceRequest request) {
        Objects.requireNonNull(request, "request");
        return infer(request, () -> request.execution() == null
                ? connectionFactory.acquire(request.appId(), request.dataSourceVersion(), request.tenantId())
                : connectionFactory.acquire(request.execution(), request.dataSourceVersion()));
    }

    @Override
    public List<SqlInferredOutputColumn> infer(
            SecurityContext context,
            String sql,
            QueryDataScope dataScope,
            ExchangeDataSourceVersion dataSourceVersion,
            Long configRevisionId
    ) {
        Objects.requireNonNull(context, "context");
        if (boundConnectionFactory == null) {
            throw new IllegalStateException("BOUND_SCHEMA_INFERENCE_UNAVAILABLE");
        }
        SqlOutputSchemaInferenceRequest request = new SqlOutputSchemaInferenceRequest(
                context.appId(), sql, dataScope, dataSourceVersion, context.tenantId()
        );
        return infer(request, () -> boundConnectionFactory.openBound(
                JdbcCredentialExecution.session(context, JdbcCredentialExecution.Operation.INFER),
                dataSourceVersion.versionId(), configRevisionId
        ));
    }

    @Override
    public List<SqlInferredOutputColumn> inferPrepared(SqlOutputSchemaInferenceRequest request, ExchangeDataSourceLease lease) {
        Objects.requireNonNull(request); Objects.requireNonNull(lease);
        try (lease) {
            return inferConnection(lease.connection(), prepareInference(request).constrainedBy(lease.executionLimits()));
        }
    }

    private List<SqlInferredOutputColumn> infer(SqlOutputSchemaInferenceRequest request, LeaseSupplier leases) {
        var preparation = prepareInference(request);
        try (ExchangeDataSourceLease lease = leases.open()) {
            return inferConnection(lease.connection(), preparation.constrainedBy(lease.executionLimits()));
        } catch (SqlQueryExecutionException failure) { throw failure; }
        catch (RuntimeException failure) { throw new SqlQueryExecutionException(EXECUTION_FAILED); }
    }

    private PreparedInference prepareInference(SqlOutputSchemaInferenceRequest request) {
        if (!safetyValidator.validate(new SqlValidationRequest(
                request.sql(),
                request.dataScope(),
                request.dataSourceVersion()
        )).valid()) {
            throw new SqlQueryExecutionException(SQL_INVALID);
        }

        NamedParameterSql compiled;
        try {
            compiled = NamedParameterSql.compileForMetadata(request.sql(), SECURITY_PARAMETERS);
        } catch (IllegalArgumentException exception) {
            throw new SqlQueryExecutionException(SQL_INVALID);
        }

        ResourceLimits limits = ResourceLimits.parse(
                objectMapper,
                request.dataSourceVersion().resourcePolicyJson()
        );
        return new PreparedInference(compiled, limits, JdbcDatabaseStrategies.require(request.dataSourceVersion().databaseType()));
    }

    private record PreparedInference(NamedParameterSql compiled, ResourceLimits limits, JdbcDatabaseStrategy strategy) {
        PreparedInference constrainedBy(io.saasforge.dataexchange.application.port.SqlExecutionLimits cap) {
            Objects.requireNonNull(cap, "effective execution limits");
            return new PreparedInference(compiled, new ResourceLimits(
                    Math.min(limits.statementTimeoutMillis(), cap.statementTimeoutMillis()),
                    Math.min(limits.lockTimeoutMillis(), cap.lockTimeoutMillis())), strategy);
        }
    }

    private List<SqlInferredOutputColumn> inferConnection(Connection connection, PreparedInference preparation) {
        try {
            preparation.strategy().beginRead(connection, preparation.limits().statementTimeoutMillis(),
                    preparation.limits().lockTimeoutMillis());
            List<SqlInferredOutputColumn> columns;
            try (PreparedStatement statement = connection.prepareStatement(
                    preparation.strategy().transactional() ? preparation.compiled().jdbcSql()
                            : "SELECT * FROM (" + preparation.compiled().jdbcSql() + ") AS exchange_schema LIMIT 0")) {
                preparation.strategy().configureStatement(statement, preparation.limits().statementTimeoutMillis(),
                        preparation.limits().lockTimeoutMillis());
                ResultSetMetaData metadata;
                if (!preparation.strategy().transactional()) {
                    for (int index = 1; index <= preparation.compiled().parameterNames().size(); index++) {
                        statement.setObject(index, null);
                    }
                    try (var result = statement.executeQuery()) {
                        columns = columns(result.getMetaData());
                    }
                    return columns;
                }
                metadata = statement.getMetaData();
                if (metadata == null) {
                    throw new SqlQueryExecutionException(EXECUTION_FAILED);
                }
                columns = columns(metadata);
            }
            preparation.strategy().completeRead(connection);
            return columns;
        } catch (SqlQueryExecutionException exception) {
            rollback(connection, preparation.strategy());
            throw exception;
        } catch (SQLException | RuntimeException exception) {
            rollback(connection, preparation.strategy());
            throw new SqlQueryExecutionException(JdbcSqlFailures.isTimeout(exception, preparation.strategy().type())
                    ? "EXCHANGE_QUERY_TIMEOUT" : EXECUTION_FAILED);
        }
    }

    @FunctionalInterface
    private interface LeaseSupplier {
        ExchangeDataSourceLease open();
    }

    private List<SqlInferredOutputColumn> columns(ResultSetMetaData metadata)
            throws SQLException {
        int columnCount = metadata.getColumnCount();
        if (columnCount <= 0 || columnCount > 64) {
            throw new SqlQueryExecutionException(EXECUTION_FAILED);
        }
        List<SqlInferredOutputColumn> columns = new ArrayList<>(columnCount);
        Set<String> names = new HashSet<>();
        for (int index = 1; index <= columnCount; index++) {
            String name = metadata.getColumnLabel(index);
            if (!validIdentifier(name) || !names.add(name)) {
                throw new SqlQueryExecutionException(EXECUTION_FAILED);
            }
            columns.add(new SqlInferredOutputColumn(
                    name,
                    outputType(metadata.getColumnType(index), metadata.getColumnTypeName(index)),
                    false
            ));
        }
        return List.copyOf(columns);
    }

    private static String outputType(int jdbcType, String typeName) {
        if (JdbcScalarValues.isIntegerType(typeName)) return "INTEGER";
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> "INTEGER";
            case Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE -> "DECIMAL";
            case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
            case Types.DATE -> "DATE";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> "TIME";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIME";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BINARY";
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                    Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR -> "STRING";
            case Types.OTHER -> objectLikeType(typeName);
            default -> throw new SqlQueryExecutionException(EXECUTION_FAILED);
        };
    }

    private static String objectLikeType(String typeName) {
        String normalized = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        if ("uuid".equals(normalized) || "inet".equals(normalized)) {
            return "STRING";
        }
        if ("json".equals(normalized) || "jsonb".equals(normalized)) {
            return "JSON";
        }
        throw new SqlQueryExecutionException(EXECUTION_FAILED);
    }

    private static boolean validIdentifier(String value) {
        if (value == null
                || value.isBlank()
                || value.length() > POSTGRES_IDENTIFIER_LIMIT
                || !value.equals(value.toLowerCase(Locale.ROOT))
                || !(value.charAt(0) >= 'a' && value.charAt(0) <= 'z')) {
            return false;
        }
        for (int index = 1; index < value.length(); index++) {
            char current = value.charAt(index);
            if (!((current >= 'a' && current <= 'z')
                    || (current >= '0' && current <= '9')
                    || current == '_')) {
                return false;
            }
        }
        return true;
    }

    private void rollback(Connection connection, JdbcDatabaseStrategy strategy) {
        if (connection == null) {
            return;
        }
        try {
            strategy.rollbackRead(connection);
        } catch (SQLException ignored) {
            // Preserve the sanitized primary failure.
        }
    }

    private record ResourceLimits(
            int statementTimeoutMillis,
            int lockTimeoutMillis
    ) {

        private static ResourceLimits parse(ObjectMapper objectMapper, String policyJson) {
            try {
                JsonNode policy = objectMapper.readTree(policyJson);
                return new ResourceLimits(
                        positiveInt(policy, "statementTimeout", 30_000),
                        positiveInt(policy, "lockTimeout", 5_000)
                );
            } catch (Exception exception) {
                throw new SqlQueryExecutionException(EXECUTION_FAILED);
            }
        }

        private static int positiveInt(JsonNode policy, String name, int defaultValue) {
            JsonNode value = policy.get(name);
            if (value == null) {
                return defaultValue;
            }
            int result;
            try {
                result = value.decimalValue().stripTrailingZeros().intValueExact();
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException("Invalid resource limit", exception);
            }
            if (!value.isNumber() || result <= 0) {
                throw new IllegalArgumentException("Invalid resource limit");
            }
            return result;
        }
    }
}
