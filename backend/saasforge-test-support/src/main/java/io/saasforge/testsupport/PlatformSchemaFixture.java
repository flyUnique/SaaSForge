package io.saasforge.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import javax.sql.DataSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Exercises the exact current initialization used by the application. */
public final class PlatformSchemaFixture {
    public static final int BASELINE_PLATFORM_TABLE_COUNT = 395;
    public static final int CURRENT_PLATFORM_TABLE_COUNT = 407;

    private static final String RESOURCES = "classpath*:saasforge-test-schema/V*.sql";

    private PlatformSchemaFixture() {
    }

    public static String schemaSql() {
        try {
            Resource[] migrations = new PathMatchingResourcePatternResolver().getResources(RESOURCES);
            if (migrations.length == 0) {
                throw new IllegalStateException("Current platform initialization is missing");
            }
            Arrays.sort(migrations, Comparator.comparing(Resource::getFilename));
            var sql = new StringBuilder();
            for (Resource migration : migrations) {
                try (var stream = migration.getInputStream()) {
                    sql.append(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
                }
            }
            return sql.toString();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    public static void initialize(DataSource source) throws SQLException {
        try (var connection = source.getConnection()) {
            boolean originalAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(schemaSql());
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            } finally {
                connection.setAutoCommit(originalAutoCommit);
            }
        }
    }

    public static void seedScope(DataSource source, long appId, long tenantId) throws SQLException {
        if (appId <= 0 || tenantId <= 0) {
            throw new IllegalArgumentException("Test scope IDs must be positive");
        }
        try (var connection = source.getConnection()) {
            boolean originalAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
            try (var app = connection.prepareStatement("""
                    insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at)
                    values (?,?,?,'BUSINESS','ACTIVE',now(),now()) on conflict(id) do nothing
                    """)) {
                app.setLong(1, appId);
                app.setString(2, "app-" + appId);
                app.setString(3, "App " + appId);
                app.executeUpdate();
            }
            try (var tenant = connection.prepareStatement("""
                    insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                    values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict(id) do nothing
                    """)) {
                tenant.setLong(1, tenantId);
                tenant.setString(2, "tenant-" + tenantId);
                tenant.setString(3, "Tenant " + tenantId);
                tenant.executeUpdate();
            }
            connection.commit();
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            } finally {
                connection.setAutoCommit(originalAutoCommit);
            }
        }
    }
}
