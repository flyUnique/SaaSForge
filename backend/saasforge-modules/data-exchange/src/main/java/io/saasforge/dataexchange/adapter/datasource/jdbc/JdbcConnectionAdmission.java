package io.saasforge.dataexchange.adapter.datasource.jdbc;

import java.io.FilterInputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.NClob;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLXML;
import java.sql.Statement;
import java.sql.Struct;
import java.sql.Types;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Holds the driver object behind the same check at every JDBC operation that can dispatch new SQL. */
public final class JdbcConnectionAdmission {

    private static final Set<String> CONNECTION_DISPATCH = Set.of(
            "createStatement", "prepareStatement", "prepareCall", "getMetaData", "isValid",
            "setReadOnly", "setAutoCommit", "setTransactionIsolation", "setCatalog", "setSchema",
            "setHoldability", "setSavepoint", "releaseSavepoint", "setClientInfo",
            "setShardingKey", "setShardingKeyIfValid", "createArrayOf", "createStruct",
            "getCatalog", "getSchema", "getTransactionIsolation", "getClientInfo"
    );

    private static final Set<String> STATEMENT_DISPATCH = Set.of("addBatch", "getMetaData", "getParameterMetaData",
            "setArray", "setBlob", "setClob", "setNClob", "setSQLXML", "setRef", "setObject", "setNull");
    private static final Set<String> RESULT_SET_DISPATCH = Set.of("getMetaData", "insertRow", "deleteRow", "refreshRow",
            "getArray", "getBlob", "getClob", "getNClob", "getSQLXML", "getRef");
    private static final Set<String> TYPE_DEPENDENT_READS = Set.of("getObject", "getString", "getNString",
            "getBinaryStream", "getCharacterStream", "getNCharacterStream", "getAsciiStream", "getUnicodeStream");
    private static final Set<Integer> SCALAR_SQL_TYPES = Set.of(
            Types.NULL, Types.BOOLEAN, Types.BIT, Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
            Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE, Types.CHAR, Types.VARCHAR,
            Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR, Types.BINARY, Types.VARBINARY,
            Types.LONGVARBINARY, Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP,
            Types.TIMESTAMP_WITH_TIMEZONE);
    private static final Set<String> OTHER_SCALAR_TYPES = Set.of("uuid", "inet", "json", "jsonb");
    private static final Set<String> DEFERRED_LOB_WRITES = Set.of("setBinaryStream", "setCharacterStream",
            "setAsciiStream", "setResult");

    private JdbcConnectionAdmission() {
    }

    static Connection guard(Connection connection, Runnable admit) {
        return wrap(Connection.class, connection, admit, null, null);
    }

    /** ClickHouse needs driver-local settings for the exact server budgets. No driver object leaves this method. */
    public static void configureClickHouseRead(Statement statement, int timeoutMillis, int lockTimeoutMillis)
            throws SQLException {
        Statement delegate = statement;
        if (Proxy.isProxyClass(statement.getClass()) && Proxy.getInvocationHandler(statement) instanceof Guard guard) {
            delegate = (Statement) guard.delegate;
        }
        delegate.unwrap(com.clickhouse.jdbc.StatementImpl.class).getLocalSettings()
                .serverSetting("max_execution_time", BigDecimal.valueOf(timeoutMillis, 3).toPlainString())
                .serverSetting("lock_acquire_timeout", String.valueOf(lockTimeoutMillis / 1000))
                .serverSetting("timeout_overflow_mode", "throw")
                .serverSetting("timeout_before_checking_execution_speed", "0");
    }

    private static <T> T wrap(Class<T> type, T delegate, Runnable admit, Connection connection, Statement statement) {
        return wrap(type, delegate, admit, connection, statement,
                type == ResultSet.class ? new ResultTypes() : null);
    }

    private static <T> T wrap(Class<T> type, T delegate, Runnable admit, Connection connection, Statement statement,
            ResultTypes resultTypes) {
        return type.cast(Proxy.newProxyInstance(JdbcConnectionAdmission.class.getClassLoader(),
                new Class<?>[]{type}, new Guard(type, delegate, admit, connection, statement, resultTypes)));
    }

    private static final class ResultTypes {
        private final Map<Integer, String> names = new HashMap<>();
        private final Map<Integer, Integer> codes = new HashMap<>();

        private void observed(String method, Object[] args, Object result) {
            if ("getColumnTypeName".equals(method)) names.put((Integer) args[0], (String) result);
            if ("getColumnType".equals(method)) codes.put((Integer) args[0], (Integer) result);
        }

        private boolean bufferedScalar(Object[] args) {
            if (args.length != 1 || !(args[0] instanceof Integer column)) return false;
            String name = names.get(column);
            Integer code = codes.get(column);
            if (name == null || code == null) return false;
            return SCALAR_SQL_TYPES.contains(code)
                    || code == Types.OTHER && OTHER_SCALAR_TYPES.contains(name.toLowerCase(Locale.ROOT));
        }
    }

    private record Guard(Class<?> type, Object delegate, Runnable admit, Connection connection, Statement statement,
            ResultTypes resultTypes)
            implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "unwrap" -> {
                    Class<?> requested = (Class<?>) args[0];
                    if (requested.isInstance(proxy)) return requested.cast(proxy);
                    throw new SQLException("JDBC driver access is unavailable");
                }
                case "isWrapperFor" -> { return ((Class<?>) args[0]).isInstance(proxy); }
                case "getConnection" -> { return connection; }
                case "getStatement" -> { return statement; }
                case "toString" -> { return "Guarded JDBC " + type.getSimpleName(); }
                case "equals" -> { return proxy == args[0]; }
                case "hashCode" -> { return System.identityHashCode(proxy); }
                default -> { }
            }

            if (isLob() && DEFERRED_LOB_WRITES.contains(name)) {
                throw new SQLFeatureNotSupportedException("Deferred JDBC writes are unavailable");
            }
            if (dispatches(name, args)) admit.run();
            Object result;
            try {
                result = method.invoke(delegate, unwrapArguments(args));
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }

            if (type == ResultSetMetaData.class && resultTypes != null) resultTypes.observed(name, args, result);
            Connection owner = proxy instanceof Connection current ? current : connection;
            return guardResult(result, owner, proxy instanceof Statement parent ? parent : statement);
        }

        private Object guardResult(Object result, Connection owner, Statement parent) {
            if (result instanceof CallableStatement child) return wrap(CallableStatement.class, child, admit, owner, null);
            if (result instanceof PreparedStatement child) return wrap(PreparedStatement.class, child, admit, owner, null);
            if (result instanceof Statement child) return wrap(Statement.class, child, admit, owner, null);
            if (result instanceof DatabaseMetaData child) return wrap(DatabaseMetaData.class, child, admit, owner, null);
            if (result instanceof ResultSet child) return wrap(ResultSet.class, child, admit, owner, parent);
            if (result instanceof ResultSetMetaData child) return wrap(ResultSetMetaData.class, child, admit, owner, null,
                    resultTypes);
            if (result instanceof ParameterMetaData child) return wrap(ParameterMetaData.class, child, admit, owner, null);
            if (result instanceof Array child) return wrap(Array.class, child, admit, owner, parent);
            if (result instanceof Blob child) return wrap(Blob.class, child, admit, owner, parent);
            if (result instanceof NClob child) return wrap(NClob.class, child, admit, owner, parent);
            if (result instanceof Clob child) return wrap(Clob.class, child, admit, owner, parent);
            if (result instanceof SQLXML child) return wrap(SQLXML.class, child, admit, owner, parent);
            if (result instanceof Ref child) return wrap(Ref.class, child, admit, owner, parent);
            if (result instanceof Struct child) return wrap(Struct.class, child, admit, owner, parent);
            if (result instanceof Object[] values && (type == Array.class || type == Struct.class)) {
                Object[] guarded = java.util.Arrays.copyOf(values, values.length, Object[].class);
                boolean changed = false;
                for (int index = 0; index < values.length; index++) {
                    guarded[index] = guardResult(values[index], owner, parent);
                    changed |= guarded[index] != values[index];
                }
                return changed ? guarded : result;
            }
            if (isLob() && result instanceof InputStream stream) return guardLobStream(stream, admit);
            if (isLob() && result instanceof Reader reader) return guardLobReader(reader, admit);
            return result;
        }

        private Object[] unwrapArguments(Object[] args) {
            if (args == null) return null;
            for (int index = 0; index < args.length; index++) {
                Object value = args[index];
                if (value != null && Proxy.isProxyClass(value.getClass())
                        && Proxy.getInvocationHandler(value) instanceof Guard guard && guard.admit == admit) {
                    args[index] = guard.delegate;
                }
            }
            return args;
        }

        private boolean isLob() {
            return type == Blob.class || type == Clob.class || type == NClob.class || type == SQLXML.class;
        }

        private boolean dispatches(String name, Object[] args) {
            if (type == Connection.class) return CONNECTION_DISPATCH.contains(name);
            if (type == ResultSet.class) {
                // Cached metadata permits scalar row conversion. Refcursors and locators can start new SQL.
                return name.startsWith("update") || RESULT_SET_DISPATCH.contains(name)
                        || TYPE_DEPENDENT_READS.contains(name) && !resultTypes.bufferedScalar(args);
            }
            if (Statement.class.isAssignableFrom(type)) {
                return name.startsWith("execute") || STATEMENT_DISPATCH.contains(name);
            }
            // Metadata and locators may do lazy SQL. Resource release can still clean up an admitted operation.
            return !"free".equals(name);
        }
    }

    private static InputStream guardLobStream(InputStream stream, Runnable admit) {
        return new FilterInputStream(stream) {
            @Override public int read() throws IOException {
                admit.run();
                return super.read();
            }

            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                admit.run();
                return super.read(bytes, offset, length);
            }

            @Override public long skip(long count) throws IOException {
                admit.run();
                return super.skip(count);
            }

            @Override public int available() throws IOException {
                admit.run();
                return super.available();
            }

            @Override public void reset() throws IOException {
                admit.run();
                super.reset();
            }
        };
    }

    private static Reader guardLobReader(Reader reader, Runnable admit) {
        return new FilterReader(reader) {
            @Override public int read() throws IOException {
                admit.run();
                return super.read();
            }

            @Override public int read(char[] chars, int offset, int length) throws IOException {
                admit.run();
                return super.read(chars, offset, length);
            }

            @Override public long skip(long count) throws IOException {
                admit.run();
                return super.skip(count);
            }

            @Override public boolean ready() throws IOException {
                admit.run();
                return super.ready();
            }

            @Override public void reset() throws IOException {
                admit.run();
                super.reset();
            }
        };
    }
}
