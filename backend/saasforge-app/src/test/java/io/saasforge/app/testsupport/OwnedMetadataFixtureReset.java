package io.saasforge.app.testsupport;

import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;
import java.util.regex.Pattern;

/** Reset declared table families only inside the caller's disposable PostgreSQL database. */
public final class OwnedMetadataFixtureReset {
    public enum Family {
        BI("bi_"), REPORTING("report_"), NOTIFICATION("message_", "inbox_"),
        METADATA("metadata_"), EXCHANGE("exchange_"),
        NATIVE_INSTALLATION("document_template_installation_", "agent_metadata_installation_", "ai_prompt_installation_");

        private final String[] prefixes;
        Family(String... prefixes) { this.prefixes = prefixes; }
    }

    private static final Pattern TABLE_NAME = Pattern.compile("[a-z][a-z0-9_]*");

    private OwnedMetadataFixtureReset() { }

    public static void reset(JdbcTemplate jdbc, PostgreSQLContainer container, Family... families) {
        if (!container.isRunning() || families.length == 0) {
            throw new IllegalStateException("Running disposable PostgreSQL and declared table families required");
        }
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            var actual = connection.getMetaData().getURL().split("\\?", 2)[0];
            var expected = container.getJdbcUrl().split("\\?", 2)[0];
            if (!expected.equals(actual) || !container.getDatabaseName().equals(connection.getCatalog())
                    || !container.getUsername().equals(connection.getMetaData().getUserName())
                    || !"public".equals(connection.getSchema())) {
                throw new IllegalStateException("Refusing to reset a different database");
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot verify disposable test database", failure);
        }
        var prefixes = Arrays.stream(families).flatMap(family -> Arrays.stream(family.prefixes)).distinct().toList();
        var tables = jdbc.queryForList("select tablename from pg_tables where schemaname=current_schema() order by tablename", String.class)
                .stream().filter(table -> prefixes.stream().anyMatch(table::startsWith)).toList();
        if (tables.isEmpty() || tables.stream().anyMatch(table -> !TABLE_NAME.matcher(table).matches())) {
            throw new IllegalStateException("Invalid declared fixture table inventory");
        }
        // No CASCADE: an undeclared referencing family must be added explicitly by the caller.
        jdbc.execute("truncate table " + String.join(",", tables));
    }
}
