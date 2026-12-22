package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.adapter.datasource.jdbc.clickhouse.ClickHouseJdbcStrategy;
import io.saasforge.dataexchange.adapter.datasource.jdbc.mysql.MySqlJdbcStrategy;
import io.saasforge.dataexchange.adapter.datasource.jdbc.postgresql.PostgresJdbcStrategy;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class JdbcDatabaseStrategies {
    private static final JdbcDatabaseStrategies STANDARD = new JdbcDatabaseStrategies(List.of(
            new PostgresJdbcStrategy(), new MySqlJdbcStrategy(), new ClickHouseJdbcStrategy()));
    private final Map<ExchangeDatabaseType, JdbcDatabaseStrategy> strategies;

    public JdbcDatabaseStrategies(List<JdbcDatabaseStrategy> strategies) {
        this.strategies = strategies.stream().collect(Collectors.toUnmodifiableMap(
                JdbcDatabaseStrategy::type, Function.identity()));
    }

    public static JdbcDatabaseStrategy require(String type) {
        JdbcDatabaseStrategy strategy = STANDARD.strategies.get(ExchangeDatabaseType.require(type));
        if (strategy == null) {
            throw new IllegalArgumentException("Exchange database strategy is unavailable");
        }
        return strategy;
    }

    public static String typeFromUrl(String jdbcUrl) {
        if (jdbcUrl.startsWith("jdbc:postgresql://")) return "POSTGRESQL";
        if (jdbcUrl.startsWith("jdbc:mysql://")) return "MYSQL";
        if (jdbcUrl.startsWith("jdbc:clickhouse:http://") || jdbcUrl.startsWith("jdbc:clickhouse:https://")) return "CLICKHOUSE";
        throw new IllegalArgumentException("Exchange JDBC protocol is unsupported");
    }
}
