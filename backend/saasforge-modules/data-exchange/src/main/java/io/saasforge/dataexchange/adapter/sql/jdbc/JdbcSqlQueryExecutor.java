package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategies;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.RowBatchConsumer;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.SqlResultReadGuard;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.application.query.PublishedQueryResultException;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class JdbcSqlQueryExecutor implements SqlQueryExecutor {

    private static final String PARAMETER_INVALID = "EXCHANGE_QUERY_PARAMETER_INVALID";
    private static final String VERSION_MISMATCH = "EXCHANGE_DATA_SOURCE_VERSION_MISMATCH";
    private static final String SQL_INVALID = "EXCHANGE_SQL_VALIDATION_FAILED";
    private static final String EXECUTION_FAILED = "EXCHANGE_QUERY_EXECUTION_FAILED";
    private static final String QUERY_TIMEOUT = "EXCHANGE_QUERY_TIMEOUT";
    private static final String TENANT_PARAMETER = "__tenantId";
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
    private final JdbcDataScopeBinder dataScopeBinder;
    private final SchemaRegistry schemaRegistry = SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12
    );

    public JdbcSqlQueryExecutor(
            DataSourceConnectionFactory connectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper,
            JdbcDataScopeBinder dataScopeBinder
    ) {
        this(connectionFactory, connectionFactory instanceof BoundDataSourceConnectionFactory bound ? bound : null,
                safetyValidator, objectMapper, dataScopeBinder);
    }

    public JdbcSqlQueryExecutor(
            DataSourceConnectionFactory connectionFactory,
            BoundDataSourceConnectionFactory boundConnectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper,
            JdbcDataScopeBinder dataScopeBinder
    ) {
        this.boundConnectionFactory = boundConnectionFactory;
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory");
        this.safetyValidator = Objects.requireNonNull(safetyValidator, "safetyValidator");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.dataScopeBinder = Objects.requireNonNull(dataScopeBinder, "dataScopeBinder");
    }

    public JdbcSqlQueryExecutor(
            DataSourceConnectionFactory connectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper,
            PostgresSessionContext sessionContext
    ) {
        this(
                connectionFactory,
                safetyValidator,
                objectMapper,
                new JdbcDataScopeBinder(
                        sessionContext,
                        objectMapper,
                        DataScopeGuardProfileRegistry.firstPhase()
                )
        );
    }

    @Override
    public void stream(SqlQueryRequest request, RowBatchConsumer consumer) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(consumer, "consumer");
        requireExactVersion(request);
        int jdbcMaxRows;
        try {
            jdbcMaxRows = Math.addExact(request.maxRows(), 1);
        } catch (ArithmeticException exception) {
            throw new SqlQueryExecutionException(PARAMETER_INVALID);
        }

        Map<String, Object> parameters = trustedParameters(request);
        validateUserParameters(request);
        if (!safetyValidator.validate(new SqlValidationRequest(
                request.queryVersion().sql(),
                request.queryVersion().dataScope(),
                request.dataSourceVersion(),
                request.queryVersion().outputSchemaJson(),
                request.queryVersion().securityScopeContract(),
                request.dataScopes()
        )).valid()) {
            throw new SqlQueryExecutionException(SQL_INVALID);
        }
        SqlOutputContract outputContract;
        try {
            outputContract = SqlOutputContract.parse(
                    objectMapper,
                    request.queryVersion().outputSchemaJson()
            );
        } catch (IllegalArgumentException exception) {
            throw new SqlQueryExecutionException(SQL_INVALID);
        }
        JsonNode schemaNode = readJson(request.queryVersion().parameterSchemaJson());
        Set<String> userParameterNames = propertyNames(schemaNode);
        NamedParameterSql compiled;
        try {
            compiled = NamedParameterSql.compile(
                    request.queryVersion().sql(),
                    userParameterNames,
                    parameters.keySet(), parameters,
                    !"POSTGRESQL".equals(request.dataSourceVersion().databaseType())
            );
        } catch (IllegalArgumentException exception) {
            throw new SqlQueryExecutionException(PARAMETER_INVALID);
        }

        ResourceLimits limits = ResourceLimits.parse(
                objectMapper,
                request.dataSourceVersion().resourcePolicyJson(),
                request.fetchSize()
        );
        List<Map<String, Object>> rows = execute(
                request,
                compiled,
                parameters,
                limits,
                jdbcMaxRows,
                outputContract, consumer
        );
        deliver(rows, request.fetchSize() > limits.fetchSize() ? limits.fetchSize() : request.fetchSize(), consumer);
    }

    private void requireExactVersion(SqlQueryRequest request) {
        ExchangeQueryVersion query = request.queryVersion();
        if (!query.dataSourceId().equals(request.dataSourceVersion().dataSourceId())
                || !query.dataSourceVersionId().equals(request.dataSourceVersion().versionId())
                || !query.dataSourceVersionDigest().equals(request.dataSourceVersion().contentDigest())) {
            throw new SqlQueryExecutionException(VERSION_MISMATCH);
        }
    }

    private Map<String, Object> trustedParameters(SqlQueryRequest request) {
        Map<String, Object> trusted = new HashMap<>(request.systemParameters());
        if (trusted.containsKey("__appId")) {
            throw new SqlQueryExecutionException(PARAMETER_INVALID);
        }
        if (request.queryVersion().securityScopeContract() != null) {
            if (trusted.keySet().stream().anyMatch(SECURITY_PARAMETERS::contains)) {
                throw new SqlQueryExecutionException(PARAMETER_INVALID);
            }
            trusted.putAll(dataScopeBinder.trustedParameters(request.appId(), request.tenantId(), request.dataScopes(), request.queryVersion().securityScopeContract()));
        }
        trusted.put("__appId", request.appId());
        for (String userName : request.userParameters().keySet()) {
            if (userName.startsWith("__")
                    || SECURITY_PARAMETERS.contains(userName)
                    || trusted.containsKey(userName)) {
                throw new SqlQueryExecutionException(PARAMETER_INVALID);
            }
        }
        trusted.putAll(request.userParameters());
        return Collections.unmodifiableMap(trusted);
    }

    private void validateUserParameters(SqlQueryRequest request) {
        try {
            JsonNode schemaNode = readJson(request.queryVersion().parameterSchemaJson());
            Schema schema = schemaRegistry.getSchema(schemaNode);
            if (!schema.validate(objectMapper.valueToTree(request.userParameters())).isEmpty()) {
                throw new SqlQueryExecutionException(PARAMETER_INVALID);
            }
        } catch (SqlQueryExecutionException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new SqlQueryExecutionException(PARAMETER_INVALID);
        }
    }

    private List<Map<String, Object>> execute(
            SqlQueryRequest request,
            NamedParameterSql compiled,
            Map<String, Object> parameters,
            ResourceLimits limits,
            int jdbcMaxRows,
            SqlOutputContract outputContract,
            RowBatchConsumer consumer
    ) {
        JdbcDatabaseStrategy strategy = JdbcDatabaseStrategies.require(request.dataSourceVersion().databaseType());
        try (ExchangeDataSourceLease lease = acquire(request)) {
            return executeRead(lease, strategy, request, compiled, parameters, limits, jdbcMaxRows, outputContract, consumer);
        } catch (ExportRowLimitExceededException | PublishedQueryResultException exception) {
            throw exception;
        } catch (SQLException | RuntimeException exception) {
            if (exception instanceof SqlQueryExecutionException sqlException) {
                throw sqlException;
            }
            if (JdbcSqlFailures.isTimeout(exception, strategy.type())) {
                throw new SqlQueryExecutionException(QUERY_TIMEOUT);
            }
            throw new SqlQueryExecutionException(EXECUTION_FAILED);
        }
    }

    private List<Map<String, Object>> executeRead(
            ExchangeDataSourceLease lease,
            JdbcDatabaseStrategy strategy,
            SqlQueryRequest request,
            NamedParameterSql compiled,
            Map<String, Object> parameters,
            ResourceLimits limits,
            int jdbcMaxRows,
            SqlOutputContract outputContract,
            RowBatchConsumer consumer
    ) throws SQLException {
        Connection connection = lease.connection();
        try {
            var cap = Objects.requireNonNull(lease.executionLimits(), "effective execution limits");
            limits = new ResourceLimits(Math.min(limits.statementTimeoutMillis(), cap.statementTimeoutMillis()),
                    Math.min(limits.lockTimeoutMillis(), cap.lockTimeoutMillis()), Math.min(limits.fetchSize(), cap.fetchSize()));
            int timeoutMillis = (int) Math.min(limits.statementTimeoutMillis(), Math.max(1L, request.timeout().toMillis()));
            strategy.beginRead(connection, timeoutMillis, limits.lockTimeoutMillis());
            if (request.queryVersion().dataScope() == QueryDataScope.TENANT
                    && request.dataSourceVersion().tenantIsolationMode()
                    == TenantIsolationMode.DATABASE_POLICY) {
                if (request.queryVersion().securityScopeContract().enforcementMode()
                        == QueryScopeEnforcementMode.DATABASE_POLICY) {
                    dataScopeBinder.bindDatabasePolicy(
                            connection,
                            request.tenantId(),
                            request.dataScopes(),
                            request.queryVersion().securityScopeContract()
                    );
                }
            }

            List<Map<String, Object>> rows;
            try (PreparedStatement statement = connection.prepareStatement(compiled.jdbcSql())) {
                statement.setFetchSize(limits.fetchSize());
                statement.setMaxRows(jdbcMaxRows);
                strategy.configureStatement(statement, timeoutMillis, limits.lockTimeoutMillis());
                bind(connection, statement, compiled.parameterNames(), compiled.boundParameters(parameters));
                try (ResultSet resultSet = executeQuery(statement, strategy)) {
                    rows = bufferRows(
                            resultSet,
                            request.maxRows(),
                            outputContract,
                            request.resultReadGuard(),
                            request.deliveryMode(), limits.fetchSize(), consumer
                    );
                }
            }
            strategy.completeRead(connection);
            return rows;
        } catch (SQLException | RuntimeException failure) {
            // Roll back while this request still owns the lease.
            rollback(connection, strategy);
            throw failure;
        }
    }

    private ExchangeDataSourceLease acquire(SqlQueryRequest request) {
        if (request.connectionBinding() == null) {
            return request.execution() == null
                    ? connectionFactory.acquire(request.appId(), request.dataSourceVersion(), request.tenantId())
                    : connectionFactory.acquire(request.execution(), request.dataSourceVersion());
        }
        if (boundConnectionFactory == null) {
            throw new SqlQueryExecutionException("QUERY_VERSION_BINDING_UNAVAILABLE");
        }
        return request.execution() == null
                ? boundConnectionFactory.openBound(request.connectionBinding().context(),
                        request.dataSourceVersion().versionId(), request.connectionBinding().configRevisionId())
                : boundConnectionFactory.openBound(request.execution(), request.dataSourceVersion().versionId(),
                        request.connectionBinding().configRevisionId());
    }

    private ResultSet executeQuery(PreparedStatement statement, JdbcDatabaseStrategy strategy) throws SQLException {
        try {
            return statement.executeQuery();
        } catch (SQLException exception) {
            if (JdbcSqlFailures.isTimeout(exception, strategy.type())) {
                try {
                    statement.cancel();
                } catch (SQLException ignored) {
                    // The original timeout remains the relevant failure.
                }
            }
            throw exception;
        }
    }

    private void bind(
            Connection connection,
            PreparedStatement statement,
            List<String> orderedNames,
            Map<String, Object> parameters
    ) throws SQLException {
        for (int index = 0; index < orderedNames.size(); index++) {
            String name = orderedNames.get(index);
            if (!parameters.containsKey(name)) {
                throw new SqlQueryExecutionException(PARAMETER_INVALID);
            }
            dataScopeBinder.bindQueryParameter(
                    connection,
                    statement,
                    index + 1,
                    name,
                    parameters.get(name)
            );
        }
    }

    private List<Map<String, Object>> bufferRows(
            ResultSet resultSet,
            int maxRows,
            SqlOutputContract outputContract,
            SqlResultReadGuard resultReadGuard,
            io.saasforge.dataexchange.application.port.SqlResultDeliveryMode deliveryMode,
            int batchSize,
            RowBatchConsumer consumer
    )
            throws SQLException {
        ResultSetMetaData metadata = resultSet.getMetaData();
        if (!outputContract.matchesMetadata(metadata)) {
            throw new SqlQueryExecutionException(EXECUTION_FAILED);
        }
        int columnCount = metadata.getColumnCount();
        List<String> labels = new ArrayList<>(columnCount);
        List<JdbcScalarValues.ReadType> readTypes = new ArrayList<>(columnCount);
        Set<String> uniqueLabels = new HashSet<>();
        for (int column = 1; column <= columnCount; column++) {
            String label = metadata.getColumnLabel(column);
            if (label == null || label.isBlank() || !uniqueLabels.add(label)) {
                throw new SqlQueryExecutionException(EXECUTION_FAILED);
            }
            labels.add(label);
            readTypes.add(JdbcScalarValues.readType(metadata, column));
        }
        if (resultReadGuard != null) {
            resultReadGuard.validateColumns(List.copyOf(labels));
        }

        List<Map<String, Object>> rows = new ArrayList<>(Math.min(maxRows, 1_024));
        int rowCount = 0;
        boolean streaming = deliveryMode == io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.STREAMING;
        while (resultSet.next()) {
            if (rowCount++ == maxRows) {
                throw new ExportRowLimitExceededException();
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (int column = 1; column <= columnCount; column++) {
                row.put(labels.get(column - 1), readTypes.get(column - 1).read(resultSet, column));
            }
            Map<String, Object> buffered = Collections.unmodifiableMap(new LinkedHashMap<>(row));
            if (resultReadGuard != null) {
                buffered = resultReadGuard.validateAndNormalizeRow(buffered);
            }
            rows.add(buffered);
            if (streaming && rows.size() == batchSize) {
                deliver(rows, batchSize, consumer);
                rows.clear();
            }
        }
        if (streaming) {
            deliver(rows, batchSize, consumer);
            return List.of();
        }
        return List.copyOf(rows);
    }

    private void deliver(
            List<Map<String, Object>> rows,
            int batchSize,
            RowBatchConsumer consumer
    ) {
        try {
            for (int start = 0; start < rows.size(); start += batchSize) {
                int end = Math.min(start + batchSize, rows.size());
                consumer.accept(List.copyOf(rows.subList(start, end)));
            }
        } catch (PublishedQueryResultException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new SqlQueryExecutionException(EXECUTION_FAILED);
        }
    }

    private void rollback(Connection connection, JdbcDatabaseStrategy strategy) {
        try {
            strategy.rollbackRead(connection);
        } catch (SQLException | RuntimeException ignored) {
            // Preserve the sanitized primary failure.
        }
    }

    private JsonNode readJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception exception) {
            throw new SqlQueryExecutionException(PARAMETER_INVALID);
        }
    }

    private Set<String> propertyNames(JsonNode schema) {
        Set<String> names = new HashSet<>();
        schema.path("properties").propertyNames().iterator().forEachRemaining(names::add);
        return Set.copyOf(names);
    }

    private record ResourceLimits(
            int statementTimeoutMillis,
            int lockTimeoutMillis,
            int fetchSize
    ) {

        private static ResourceLimits parse(
                ObjectMapper objectMapper,
                String policyJson,
                int requestedFetchSize
        ) {
            try {
                JsonNode policy = objectMapper.readTree(policyJson);
                return new ResourceLimits(
                        positiveInt(policy, "statementTimeout", 30_000),
                        positiveInt(policy, "lockTimeout", 5_000),
                        Math.min(positiveInt(policy, "fetchSize", requestedFetchSize), requestedFetchSize)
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
