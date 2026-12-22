package io.saasforge.bi.adapter.dataexchange;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.common.BiDatasetRowLimitException;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQueryCatalogItem;
import io.saasforge.dataexchange.application.query.PublishedQueryColumn;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionRequest;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp;
import io.saasforge.dataexchange.application.query.PublishedQueryResult;
import io.saasforge.dataexchange.application.query.PublishedQueryResultException;
import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;
import io.saasforge.security.SecurityContext;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DataExchangeBiDatasetQueryAdapter implements BiDatasetQueryPort {

    private final PublishedExchangeQueryReadService exchange;
    private final ExchangeInstallationQueryReadService releases;
    private final Clock clock;

    public DataExchangeBiDatasetQueryAdapter(
            PublishedExchangeQueryReadService exchange,
            ExchangeInstallationQueryReadService releases,
            Clock clock
    ) {
        this.exchange = Objects.requireNonNull(exchange, "exchange");
        this.releases = Objects.requireNonNull(releases, "releases");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void lockPublishedQuery(SecurityContext context, BiPublishedQuery expected) {
        var actual = catalogItem(exchange.lockCatalogItem(context, expected.queryVersionId()));
        if (!actual.equals(expected)) throw new BiRuntimeException("BI_DEPENDENCY_CHANGED", "Query changed before publication");
    }

    @Override
    public BiPublishedQuery resolvePublishedQuery(SecurityContext context, Long versionId) {
        return catalogItem(exchange.getCatalogItem(context, versionId));
    }

    @Override
    public BiPublishedQuery resolveSelectedQuery(SecurityContext context, Long versionId,
            io.saasforge.bi.application.common.BiDependencySelection selection) {
        return switch (Objects.requireNonNull(selection, "selection")) {
            case CURRENT -> resolvePublishedQuery(context, versionId);
            case PINNED -> catalogItem(exchange.getPinnedCatalogItem(context, versionId));
            case INSTALLATION -> throw invalid("native Query selection must be CURRENT or PINNED");
        };
    }

    @Override
    public void lockSelectedQuery(SecurityContext context, BiPublishedQuery expected,
            io.saasforge.bi.application.common.BiDependencySelection selection) {
        var actual = switch (Objects.requireNonNull(selection, "selection")) {
            case CURRENT -> catalogItem(exchange.lockCatalogItem(context, expected.queryVersionId()));
            case PINNED -> catalogItem(exchange.lockPinnedCatalogItem(context, expected.queryVersionId()));
            case INSTALLATION -> throw invalid("native Query selection must be CURRENT or PINNED");
        };
        if (!actual.equals(expected)) throw new BiRuntimeException("BI_DEPENDENCY_CHANGED", "Query changed before publication");
    }

    @Override
    public List<BiPublishedQuery> listCatalog(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        return exchange.listCatalog(context).stream().map(this::catalogItem).toList();
    }

    @Override
    public BiDatasetExecutionStamp resolveExecutionStamp(
            SecurityContext context,
            Long queryVersionId
    ) {
        Objects.requireNonNull(context, "context");
        PublishedQueryExecutionStamp stamp = exchange.resolveSharedExecutionStamp(
                context, Objects.requireNonNull(queryVersionId, "queryVersionId"));
        return new BiDatasetExecutionStamp(stamp.digest());
    }

    @Override
    public BiDatasetExecutionStamp resolveReleaseExecutionStamp(
            SecurityContext context,
            Long bindingId,
            Long queryVersionId,
            boolean validationOnly
    ) {
        Objects.requireNonNull(context, "context");
        PublishedQueryExecutionStamp stamp = exchange.resolveReleaseExecutionStamp(
                context, bindingId, queryVersionId, validationOnly);
        return new BiDatasetExecutionStamp(stamp.digest());
    }

    @Override
    public BiPublishedQuery resolveInstalledQuery(
            SecurityContext context,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long queryVersionId,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    ) {
        return catalogItem(releases.resolve(context, installation, queryVersionId, fence));
    }

    @Override
    public BiDatasetQueryResult execute(
            SecurityContext context,
            BiDatasetQueryRequest request,
            BiDatasetExecutionStamp expectedStamp
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(expectedStamp, "expectedStamp");
        LinkedHashMap<String, Object> parameters = new LinkedHashMap<>();
        request.parameters().forEach((name, scalar) -> {
            if (name.startsWith("__")) {
                throw invalid("system parameters are not accepted");
            }
            parameters.put(name, parameterValue(scalar));
        });
        PublishedQueryResult result;
        try {
            PublishedQueryExecutionRequest exchangeRequest = new PublishedQueryExecutionRequest(
                    request.queryVersionId(), parameters, request.maxRows(),
                    request.queryTimeoutSeconds());
            result = request.bindingId() == null
                    ? exchange.executeShared(context, exchangeRequest, expectedStamp.digest())
                    : exchange.executeRelease(
                            context, request.bindingId(), exchangeRequest,
                            expectedStamp.digest(), request.validationOnly());
        } catch (PublishedQueryResultException exception) {
            throw resultFailure(exception.code());
        } catch (SqlQueryExecutionException exception) {
            throw sqlFailure(exception.getMessage());
        }
        return mapResult(result);
    }

    private BiPublishedQuery catalogItem(PublishedQueryCatalogItem item) {
        Objects.requireNonNull(item, "catalog item");
        BiDataScopeEnforcement enforcement = switch (item.dataScopeEnforcement()) {
            case DATABASE_POLICY -> BiDataScopeEnforcement.DATABASE_POLICY;
            case SQL_GUARD -> BiDataScopeEnforcement.SQL_GUARD;
        };
        return new BiPublishedQuery(
                item.queryId(), item.queryCode(), item.queryVersionId(),
                item.queryRevisionNo(), item.queryVersionDigest(), item.dataSourceId(), item.dataSourceVersionId(),
                item.dataSourceVersionDigest(), item.parameterSchemaJson(),
                item.outputSchemaJson(), item.maxRows(), item.queryTimeoutSeconds(),
                item.dataScopeResourceCode(), enforcement,
                item.securityScopeContractDigest());
    }

    private BiDatasetQueryResult mapResult(PublishedQueryResult result) {
        Objects.requireNonNull(result, "result");
        List<PublishedQueryColumn> nativeColumns = List.copyOf(result.columns());
        List<String> columns = nativeColumns.stream().map(PublishedQueryColumn::name).toList();
        List<BiDatasetRow> rows = result.rows().stream()
                .map(row -> mapRow(nativeColumns, row))
                .toList();
        return new BiDatasetQueryResult(columns, rows, clock.instant());
    }

    private static BiDatasetRow mapRow(
            List<PublishedQueryColumn> columns,
            Map<String, Object> row
    ) {
        Objects.requireNonNull(row, "row");
        if (row.size() != columns.size()
                || !row.keySet().equals(columns.stream()
                        .map(PublishedQueryColumn::name).collect(
                                java.util.stream.Collectors.toSet()))) {
            throw invalid("row columns do not match declared columns");
        }
        LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
        for (PublishedQueryColumn column : columns) {
            values.put(column.name(), resultScalar(column, row.get(column.name())));
        }
        return new BiDatasetRow(values);
    }

    private static Object parameterValue(BiScalar scalar) {
        Objects.requireNonNull(scalar, "parameter scalar");
        if (scalar.type() == BiScalarType.NULL) {
            throw invalid("null Query parameters are unsupported");
        }
        return scalar.value();
    }

    private static BiScalar resultScalar(PublishedQueryColumn column, Object value) {
        if (value == null) {
            return new BiScalar(BiScalarType.NULL, null);
        }
        return switch (column.type()) {
            case "string" -> scalar(BiScalarType.STRING, value, String.class);
            case "boolean" -> scalar(BiScalarType.BOOLEAN, value, Boolean.class);
            case "integer" -> new BiScalar(BiScalarType.INTEGER, exactLong(value));
            case "number", "decimal" -> new BiScalar(
                    BiScalarType.DECIMAL, exactDecimal(value));
            case "date" -> scalar(BiScalarType.DATE, value, LocalDate.class);
            case "datetime" -> new BiScalar(BiScalarType.INSTANT, exactInstant(value));
            case "time" -> throw invalid("unsupported Query result scalar");
            default -> throw invalid("unsupported Query result scalar");
        };
    }

    private static BiScalar scalar(BiScalarType type, Object value, Class<?> expected) {
        if (value.getClass() != expected) {
            throw invalid("unsupported Query result scalar");
        }
        return new BiScalar(type, value);
    }

    private static Long exactLong(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof BigInteger integer) {
            try {
                return integer.longValueExact();
            } catch (ArithmeticException exception) {
                throw invalid("unsupported Query result scalar");
            }
        }
        if (value instanceof BigDecimal decimal) {
            try {
                return decimal.longValueExact();
            } catch (ArithmeticException exception) {
                throw invalid("unsupported Query result scalar");
            }
        }
        throw invalid("unsupported Query result scalar");
    }

    private static BigDecimal exactDecimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        throw invalid("unsupported Query result scalar");
    }

    private static Instant exactInstant(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof ZonedDateTime zonedDateTime) {
            return zonedDateTime.toInstant();
        }
        throw invalid("unsupported Query result scalar");
    }

    private static IllegalStateException invalid(String message) {
        return new IllegalStateException(message);
    }

    private static BiRuntimeException resultFailure(String code) {
        return switch (code) {
            case "PUBLISHED_QUERY_RESULT_BYTE_LIMIT_EXCEEDED" -> new BiRuntimeException(
                    "BI_RESULT_BYTE_LIMIT", "BI result byte limit exceeded");
            case "PUBLISHED_QUERY_RESULT_ROW_LIMIT_EXCEEDED" -> new BiDatasetRowLimitException();
            case "PUBLISHED_QUERY_RESULT_COLUMN_LIMIT_EXCEEDED",
                 "PUBLISHED_QUERY_RESULT_STRING_LIMIT_EXCEEDED" -> new BiRuntimeException(
                         "BI_RESULT_TOO_LARGE", "BI result is too large");
            case "PUBLISHED_QUERY_RESULT_SENSITIVE_COLUMN",
                 "PUBLISHED_QUERY_RESULT_DUPLICATE_COLUMN",
                 "PUBLISHED_QUERY_RESULT_UNDECLARED_COLUMN",
                 "PUBLISHED_QUERY_RESULT_MISSING_COLUMN",
                 "PUBLISHED_QUERY_RESULT_UNSUPPORTED_VALUE",
                 "PUBLISHED_QUERY_RESULT_TYPE_MISMATCH" -> new BiRuntimeException(
                         "BI_QUERY_SCHEMA_CHANGED", "BI query result schema changed");
            default -> new BiRuntimeException(
                    "BI_QUERY_UNAVAILABLE", "BI query is unavailable");
        };
    }

    private static BiRuntimeException sqlFailure(String code) {
        return switch (code) {
            case "EXCHANGE_QUERY_TIMEOUT" -> new BiRuntimeException(
                    "BI_QUERY_TIMEOUT", "BI query timed out");
            case "EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED" -> new BiDatasetRowLimitException();
            case "EXCHANGE_DATA_SOURCE_VERSION_MISMATCH" -> new BiRuntimeException(
                    "BI_DEPENDENCY_CHANGED", "BI query dependency changed");
            case "EXCHANGE_SQL_VALIDATION_FAILED",
                 "EXCHANGE_QUERY_PARAMETER_INVALID" -> new BiRuntimeException(
                         "BI_QUERY_SCHEMA_CHANGED", "BI query schema changed");
            default -> new BiRuntimeException(
                    "BI_QUERY_UNAVAILABLE", "BI query is unavailable");
        };
    }
}
