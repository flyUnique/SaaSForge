package io.saasforge.dataexchange.adapter.datasource.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

final class HikariJdbcPoolFactory implements JdbcPoolFactory {

    @Override
    public JdbcPool create(Long versionId, ResolvedJdbcConnectionProperties properties) {
        char[] password = properties.passwordCopy();
        try {
            ResolvedResourceLimits limits = properties.limits();
            HikariConfig config = new HikariConfig();
            config.setDriverClassName(properties.strategy().driverClassName());
            config.setJdbcUrl(properties.jdbcUrl());
            config.setUsername(properties.username());
            config.setPassword(new String(password));
            config.setMaximumPoolSize(limits.maxPoolSize());
            config.setMinimumIdle(0);
            config.setConnectionTimeout(limits.connectionTimeoutMillis());
            config.setValidationTimeout(Math.min(limits.connectionTimeoutMillis(), 5_000));
            properties.strategy().driverProperties(limits).forEach(
                    (key, value) -> config.addDataSourceProperty(key.toString(), value));
            config.setPoolName("saasforge-exchange-jdbc-" + versionId);
            properties.strategy().configurePool(config, limits);
            return new HikariJdbcPool(new HikariDataSource(config));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    @Override
    public JdbcPool createManaged(Long versionId, JdbcDatabaseStrategy strategy, ResolvedResourceLimits limits) {
        var source = new ManagedDriverSource(limits.connectionTimeoutMillis());
        var config = new HikariConfig();
        config.setDataSource(source);
        config.setMaximumPoolSize(limits.maxPoolSize());
        config.setMinimumIdle(0);
        config.setInitializationFailTimeout(-1);
        config.setMaxLifetime(60_000);
        config.setConnectionTimeout(limits.connectionTimeoutMillis());
        config.setValidationTimeout(Math.min(limits.connectionTimeoutMillis(), 5_000));
        config.setPoolName("saasforge-exchange-jdbc-" + versionId);
        strategy.configurePool(config, limits);
        return new HikariJdbcPool(new HikariDataSource(config), source);
    }

    private static final class ManagedDriverSource extends AbstractDataSource {
        private final AtomicReference<JdbcPool.Connector> borrower = new AtomicReference<>();
        private final int loginTimeoutSeconds;

        private ManagedDriverSource(int connectionTimeoutMillis) {
            loginTimeoutSeconds = (int) ((connectionTimeoutMillis + 999L) / 1000);
        }

        @Override
        public int getLoginTimeout() {
            return loginTimeoutSeconds;
        }

        @Override
        public Connection getConnection() throws SQLException {
            var connector = borrower.get();
            if (connector == null) throw new SQLException("No authorized JDBC borrower");
            try {
                return connector.open(() -> borrower.get() == connector);
            } catch (SQLException failure) {
                throw new SQLException("JDBC connection acquisition failed", failure.getSQLState());
            } catch (RuntimeException failure) {
                throw new SQLException("JDBC connection admission failed");
            }
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            throw new SQLException("Explicit JDBC pool credentials are unavailable");
        }
    }

    private static final class HikariJdbcPool implements JdbcPool {

        private final HikariDataSource dataSource;
        private final ManagedDriverSource managed;

        private HikariJdbcPool(HikariDataSource dataSource) {
            this(dataSource, null);
        }

        private HikariJdbcPool(HikariDataSource dataSource, ManagedDriverSource managed) {
            this.dataSource = dataSource;
            this.managed = managed;
        }

        @Override
        public Connection connection(Connector connector) throws SQLException {
            if (managed == null) return connection();
            if (!managed.borrower.compareAndSet(null, connector)) {
                throw new SQLException("JDBC pool already has an authorized borrower");
            }
            try {
                return connection();
            } finally {
                managed.borrower.compareAndSet(connector, null);
            }
        }

        @Override
        public Connection connection() throws SQLException {
            return dataSource.getConnection();
        }

        @Override
        public void close() {
            dataSource.close();
        }

        @Override
        public String toString() {
            return "HikariJdbcPool[REDACTED]";
        }
    }
}
