package io.saasforge.dataexchange.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@ConfigurationProperties(prefix = "saasforge.data-exchange")
public final class DataExchangeProperties implements AutoCloseable {

    private static final Pattern SOURCE_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    private final Limits limits = new Limits();
    private final Map<String, Source> sources = new LinkedHashMap<>();

    public Limits getLimits() {
        return limits;
    }

    public Map<String, Source> getSources() {
        return sources;
    }

    public void validate() {
        limits.validate();
        sources.forEach((name, source) -> {
            if (!SOURCE_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("data exchange source name is invalid");
            }
            Objects.requireNonNull(source, "data exchange source must not be null").validate();
            if ("current".equals(name) && !"POSTGRESQL".equals(source.getDatabaseType())) {
                throw new IllegalArgumentException("current application source must be PostgreSQL");
            }
        });
    }

    @Override
    public void close() {
        sources.values().forEach(Source::close);
    }

    @Override
    public String toString() {
        return "DataExchangeProperties[credentials=REDACTED]";
    }

    public static final class Limits {

        private int maxPoolSize = 10;
        private int maxCachedPools = 32;
        private int connectionTimeoutMillis = 30_000;
        private int statementTimeoutMillis = 30_000;
        private int lockTimeoutMillis = 5_000;
        private int fetchSize = 1_000;
        private int previewRows = 100;
        private int maxImportRows = 100_000;
        private int maxExportRows = 500_000;

        public int getMaxPoolSize() {
            return maxPoolSize;
        }

        public void setMaxPoolSize(int maxPoolSize) {
            this.maxPoolSize = maxPoolSize;
        }

        public int getMaxCachedPools() {
            return maxCachedPools;
        }

        public void setMaxCachedPools(int maxCachedPools) {
            this.maxCachedPools = maxCachedPools;
        }

        public int getConnectionTimeoutMillis() {
            return connectionTimeoutMillis;
        }

        public void setConnectionTimeoutMillis(int connectionTimeoutMillis) {
            this.connectionTimeoutMillis = connectionTimeoutMillis;
        }

        public int getStatementTimeoutMillis() {
            return statementTimeoutMillis;
        }

        public void setStatementTimeoutMillis(int statementTimeoutMillis) {
            this.statementTimeoutMillis = statementTimeoutMillis;
        }

        public int getLockTimeoutMillis() {
            return lockTimeoutMillis;
        }

        public void setLockTimeoutMillis(int lockTimeoutMillis) {
            this.lockTimeoutMillis = lockTimeoutMillis;
        }

        public int getFetchSize() {
            return fetchSize;
        }

        public void setFetchSize(int fetchSize) {
            this.fetchSize = fetchSize;
        }

        public int getPreviewRows() {
            return previewRows;
        }

        public void setPreviewRows(int previewRows) {
            this.previewRows = previewRows;
        }

        public int getMaxImportRows() {
            return maxImportRows;
        }

        public void setMaxImportRows(int maxImportRows) {
            this.maxImportRows = maxImportRows;
        }

        public int getMaxExportRows() {
            return maxExportRows;
        }

        public void setMaxExportRows(int maxExportRows) {
            this.maxExportRows = maxExportRows;
        }

        private void validate() {
            requirePositive(maxPoolSize, "maxPoolSize");
            requirePositive(maxCachedPools, "maxCachedPools");
            if (connectionTimeoutMillis < 250) {
                throw new IllegalArgumentException("connectionTimeoutMillis must be at least 250");
            }
            requirePositive(statementTimeoutMillis, "statementTimeoutMillis");
            requirePositive(lockTimeoutMillis, "lockTimeoutMillis");
            requirePositive(fetchSize, "fetchSize");
            requirePositive(previewRows, "previewRows");
            if (previewRows > 100) {
                throw new IllegalArgumentException("previewRows must not exceed 100");
            }
            requirePositive(maxImportRows, "maxImportRows");
            requirePositive(maxExportRows, "maxExportRows");
        }

        private static void requirePositive(int value, String name) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }
    }

    public static final class Source implements AutoCloseable {

        private String databaseType = "POSTGRESQL";
        private String host;
        private Integer port;
        private String database;
        private String sslMode = "VERIFY_FULL";
        private String username;
        private char[] password = new char[0];
        private boolean destroyed;

        public String getDatabaseType() { return databaseType; }

        public void setDatabaseType(String databaseType) {
            this.databaseType = io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType.require(databaseType).name();
        }

        public String getHost() {
            ensureAvailable();
            return host;
        }

        public void setHost(String host) {
            ensureAvailable();
            this.host = host;
        }

        public int getPort() {
            ensureAvailable();
            if (port != null) return port;
            return switch (databaseType) {
                case "MYSQL" -> 3306;
                case "CLICKHOUSE" -> "DISABLE".equalsIgnoreCase(sslMode) ? 8123 : 8443;
                default -> 5432;
            };
        }

        public void setPort(int port) {
            ensureAvailable();
            this.port = port;
        }

        public String getDatabase() {
            ensureAvailable();
            return database;
        }

        public void setDatabase(String database) {
            ensureAvailable();
            this.database = database;
        }

        public String getSslMode() {
            ensureAvailable();
            return sslMode;
        }

        public void setSslMode(String sslMode) {
            ensureAvailable();
            this.sslMode = sslMode;
        }

        public String getUsername() {
            ensureAvailable();
            return username;
        }

        public void setUsername(String username) {
            ensureAvailable();
            this.username = username;
        }

        public char[] getPassword() {
            return passwordCopy();
        }

        public void setPassword(char[] password) {
            ensureAvailable();
            Objects.requireNonNull(password, "password must not be null");
            Arrays.fill(this.password, '\0');
            this.password = Arrays.copyOf(password, password.length);
        }

        public char[] passwordCopy() {
            ensureAvailable();
            return Arrays.copyOf(password, password.length);
        }

        private void validate() {
            ensureAvailable();
            requireText(host);
            if (getPort() < 1 || getPort() > 65_535) {
                throw new IllegalArgumentException("data exchange source port is invalid");
            }
            requireText(database);
            requireText(sslMode);
            io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType.require(databaseType).validateTlsMode(sslMode);
            requireText(username);
        }

        @Override
        public void close() {
            if (!destroyed) {
                Arrays.fill(password, '\0');
                destroyed = true;
            }
        }

        @Override
        public String toString() {
            return "Source[REDACTED]";
        }

        private void ensureAvailable() {
            if (destroyed) {
                throw new IllegalStateException("data exchange source has been destroyed");
            }
        }

        private static void requireText(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("data exchange source property is missing");
            }
        }
    }
}
