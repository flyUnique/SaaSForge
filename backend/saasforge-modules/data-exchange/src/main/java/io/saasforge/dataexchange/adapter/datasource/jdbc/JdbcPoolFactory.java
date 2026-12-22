package io.saasforge.dataexchange.adapter.datasource.jdbc;

@FunctionalInterface
interface JdbcPoolFactory {

    JdbcPool create(Long versionId, ResolvedJdbcConnectionProperties properties);

    default JdbcPool createManaged(Long versionId, JdbcDatabaseStrategy strategy, ResolvedResourceLimits limits) {
        throw new IllegalStateException("Managed JDBC pool is unavailable");
    }
}
