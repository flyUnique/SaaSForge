package io.saasforge.dataexchange.application.query;

import tools.jackson.databind.JsonNode;
import io.saasforge.dataexchange.application.port.SqlResultReadGuard;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record PublishedQueryResult(
        List<PublishedQueryColumn> columns,
        List<Map<String, Object>> rows
) {

    private static final int MAX_COLUMNS = 64;
    private static final int MAX_ROWS = 10_000;
    private static final int MAX_STRING_CHARACTERS = 4_096;
    private static final long MAX_ENCODED_BYTES = 16L * 1_024L * 1_024L;

    public PublishedQueryResult {
        Buffer buffer = new Buffer(columns);
        buffer.accept(rows);
        columns = buffer.columns();
        rows = buffer.rows();
    }

    public static PublishedQueryResult bounded(
            List<PublishedQueryColumn> columns,
            List<Map<String, Object>> rows
    ) {
        return new PublishedQueryResult(columns, rows);
    }

    public static Buffer buffer(List<PublishedQueryColumn> columns) {
        return new Buffer(columns);
    }

    private static List<PublishedQueryColumn> validateColumns(
            List<PublishedQueryColumn> columns
    ) {
        List<PublishedQueryColumn> declared = List.copyOf(Objects.requireNonNull(columns, "columns"));
        if (declared.size() > MAX_COLUMNS) {
            throw PublishedQueryResultException.columnLimit();
        }
        Set<String> names = new HashSet<>();
        for (PublishedQueryColumn column : declared) {
            Objects.requireNonNull(column, "published query column must not be null");
            if (column.sensitive()) {
                throw PublishedQueryResultException.sensitiveColumn();
            }
            if (!names.add(column.name())) {
                throw PublishedQueryResultException.duplicateColumn();
            }
        }
        return declared;
    }

    private static Object normalize(PublishedQueryColumn column, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[]
                || value instanceof Map<?, ?>
                || value instanceof Iterable<?>
                || value.getClass().isArray()
                || value instanceof JsonNode
                || !isSupportedCarrier(value)) {
            throw PublishedQueryResultException.unsupportedValue();
        }
        return switch (column.type()) {
            case "string" -> string(value);
            case "boolean" -> requireType(value, Boolean.class);
            case "integer" -> integer(value);
            case "number", "decimal" -> decimal(value);
            case "date" -> date(value);
            case "time" -> time(value);
            case "datetime" -> dateTime(value);
            default -> throw PublishedQueryResultException.unsupportedValue();
        };
    }

    private static boolean isSupportedCarrier(Object value) {
        return value instanceof String
                || value instanceof Boolean
                || value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof BigInteger
                || value instanceof BigDecimal
                || value instanceof Float
                || value instanceof Double
                || value instanceof LocalDate
                || value instanceof java.sql.Date
                || value instanceof LocalTime
                || value instanceof java.sql.Time
                || value instanceof Timestamp
                || value instanceof Instant
                || value instanceof LocalDateTime
                || value instanceof OffsetDateTime
                || value instanceof ZonedDateTime;
    }

    private static String string(Object value) {
        if (!(value instanceof String string)) {
            throw PublishedQueryResultException.typeMismatch();
        }
        if (string.length() > MAX_STRING_CHARACTERS) {
            throw PublishedQueryResultException.stringLimit();
        }
        return string;
    }

    private static Object requireType(Object value, Class<?> type) {
        if (!type.isInstance(value)) {
            throw PublishedQueryResultException.typeMismatch();
        }
        return value;
    }

    private static Object integer(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
            return ((Number) value).longValue();
        }
        if (value instanceof Long || value instanceof BigInteger) {
            return value;
        }
        if (value instanceof BigDecimal decimal) {
            try {
                return decimal.toBigIntegerExact();
            } catch (ArithmeticException exception) {
                throw PublishedQueryResultException.typeMismatch();
            }
        }
        throw PublishedQueryResultException.typeMismatch();
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            double decimal = ((Number) value).doubleValue();
            if (Double.isFinite(decimal)) {
                return BigDecimal.valueOf(decimal);
            }
        }
        throw PublishedQueryResultException.typeMismatch();
    }

    private static LocalDate date(Object value) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        throw PublishedQueryResultException.typeMismatch();
    }

    private static LocalTime time(Object value) {
        if (value instanceof LocalTime time) {
            return time;
        }
        if (value instanceof java.sql.Time time) {
            return time.toLocalTime();
        }
        throw PublishedQueryResultException.typeMismatch();
    }

    private static Object dateTime(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof Instant || value instanceof LocalDateTime
                || value instanceof OffsetDateTime || value instanceof ZonedDateTime) {
            return value;
        }
        throw PublishedQueryResultException.typeMismatch();
    }

    private static long addEncodedBytes(long current, Object value) {
        String encoded = value == null ? "null" : value.toString();
        long result = current + encoded.getBytes(StandardCharsets.UTF_8).length;
        if (result > MAX_ENCODED_BYTES) {
            throw PublishedQueryResultException.byteLimit();
        }
        return result;
    }

    public static final class Buffer implements SqlResultReadGuard {

        private final List<PublishedQueryColumn> columns;
        private final Map<String, PublishedQueryColumn> columnsByName;
        private final List<Map<String, Object>> rows = new ArrayList<>();
        private long encodedBytes;

        private Buffer(List<PublishedQueryColumn> columns) {
            this.columns = PublishedQueryResult.validateColumns(columns);
            LinkedHashMap<String, PublishedQueryColumn> byName = new LinkedHashMap<>();
            this.columns.forEach(column -> byName.put(column.name(), column));
            this.columnsByName = Collections.unmodifiableMap(byName);
        }

        public void accept(List<Map<String, Object>> batch) {
            Objects.requireNonNull(batch, "published query row batch must not be null");
            if ((long) rows.size() + batch.size() > MAX_ROWS) {
                throw PublishedQueryResultException.rowLimit();
            }
            for (Map<String, Object> source : batch) {
                validateAndNormalizeRow(source);
            }
        }

        @Override
        public void validateColumns(List<String> columnNames) {
            Objects.requireNonNull(columnNames, "columnNames");
            List<String> declaredNames = columns.stream()
                    .map(PublishedQueryColumn::name)
                    .toList();
            if (!declaredNames.equals(columnNames)) {
                throw PublishedQueryResultException.undeclaredColumn();
            }
        }

        @Override
        public Map<String, Object> validateAndNormalizeRow(Map<String, Object> source) {
            Objects.requireNonNull(source, "published query row must not be null");
            if (rows.size() == MAX_ROWS) {
                throw PublishedQueryResultException.rowLimit();
            }
            for (String returnedName : source.keySet()) {
                if (!columnsByName.containsKey(returnedName)) {
                    throw PublishedQueryResultException.undeclaredColumn();
                }
            }
            LinkedHashMap<String, Object> normalized = new LinkedHashMap<>();
            long nextEncodedBytes = encodedBytes;
            for (PublishedQueryColumn column : columns) {
                if (!source.containsKey(column.name())) {
                    throw PublishedQueryResultException.missingColumn();
                }
                Object value = normalize(column, source.get(column.name()));
                nextEncodedBytes = addEncodedBytes(nextEncodedBytes, value);
                normalized.put(column.name(), value);
            }
            Map<String, Object> accepted = Collections.unmodifiableMap(normalized);
            encodedBytes = nextEncodedBytes;
            rows.add(accepted);
            return accepted;
        }

        public PublishedQueryResult finish() {
            return new PublishedQueryResult(columns, rows);
        }

        private List<PublishedQueryColumn> columns() {
            return columns;
        }

        private List<Map<String, Object>> rows() {
            return List.copyOf(rows);
        }
    }
}
