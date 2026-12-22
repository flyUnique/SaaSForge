package io.saasforge.app.agent;

import java.sql.SQLException;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Reset only the Agent tables inside the caller's running disposable PostgreSQL container. */
final class AgentPostgresFixtureReset {
    private static final Pattern OWNED_TABLE = Pattern.compile("agent_[a-z0-9_]+");
    private AgentPostgresFixtureReset() { }
    static void reset(JdbcTemplate jdbc, PostgreSQLContainer container) {
        if (!container.isRunning()) throw new IllegalStateException("Test PostgreSQL container required");
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            if (!container.getJdbcUrl().equals(connection.getMetaData().getURL())) throw new IllegalStateException("Refusing to reset a different database");
        } catch (SQLException failure) { throw new IllegalStateException("Cannot verify test database", failure); }
        var tables = jdbc.queryForList("select tablename from pg_tables where schemaname=current_schema() and starts_with(tablename,'agent_') order by tablename", String.class);
        if (tables.isEmpty() || tables.stream().anyMatch(table -> !OWNED_TABLE.matcher(table).matches())) throw new IllegalStateException("Invalid Agent fixture table inventory");
        jdbc.execute("truncate table " + String.join(",", tables));
    }
}
