package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Locale;

/** Keep driver-specific numeric objects and complex values out of the public row contract. */
final class JdbcScalarValues {
    private JdbcScalarValues() { }

    static boolean isIntegerType(String typeName) {
        String type = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        while ((type.startsWith("nullable(") || type.startsWith("lowcardinality(")) && type.endsWith(")")) {
            type = type.substring(type.indexOf('(') + 1, type.length() - 1);
        }
        return type.matches("u?int(8|16|32|64|128|256)");
    }

    enum ReadType {
        OBJECT, DECIMAL, WIDE_UNSIGNED;

        Object read(ResultSet rows, int column) throws SQLException {
            return switch (this) {
                case OBJECT -> rows.getObject(column);
                case DECIMAL -> rows.getBigDecimal(column);
                case WIDE_UNSIGNED -> {
                    // UInt64 exceeds Long.MAX_VALUE; preserve all 64 bits.
                    var value = rows.getBigDecimal(column);
                    yield value == null ? null : value.toBigIntegerExact();
                }
            };
        }
    }

    static ReadType readType(ResultSetMetaData metadata, int column) throws SQLException {
        String type = metadata.getColumnTypeName(column);
        String normalized = type == null ? "" : type.toLowerCase(Locale.ROOT);
        int sqlType = metadata.getColumnType(column);
        if (normalized.contains("array(") || normalized.contains("map(") || normalized.contains("tuple(")
                || sqlType == Types.ARRAY || sqlType == Types.STRUCT) {
            throw new SqlQueryExecutionException("EXCHANGE_QUERY_OUTPUT_TYPE_UNSUPPORTED");
        }
        if (normalized.contains("uint64") || normalized.contains("uint128") || normalized.contains("uint256")) {
            return ReadType.WIDE_UNSIGNED;
        }
        return sqlType == Types.DECIMAL || sqlType == Types.NUMERIC ? ReadType.DECIMAL : ReadType.OBJECT;
    }
}
