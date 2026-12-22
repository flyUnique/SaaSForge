package io.saasforge.app.db;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NoPhysicalForeignKeysSchemaPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshDatabaseHasNoPhysicalForeignKeysAndFlywayReentryDoesNotChangeData(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            int pending = flyway.info().pending().length;
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
            assertThat(flyway.info().pending()).isEmpty();
            assertNoPhysicalForeignKeys(jdbc);
            var rows = rows(jdbc);
            assertThat(rows).hasSize(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT)
                    .containsKeys("im_provider_attachment_inbox", "im_provider_channel", "im_provider_dingtalk_card",
                            "im_provider_enrollment", "im_provider_reply_address", "im_provider_route", "im_provider_runtime");
            var structure = structure(jdbc);
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(rows(jdbc)).isEqualTo(rows);
            assertThat(structure(jdbc)).isEqualTo(structure);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void structureIsForeignKeyFreeBeforeSeedingAndReentryPreservesPopulatedAppScopes(String image)
            throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var baseline = Flyway.configure().dataSource(source).locations("classpath:db/migration")
                    .target("20261117102500").load();
            assertThat(baseline.migrate().migrationsExecuted).isEqualTo(1);
            assertNoPhysicalForeignKeys(jdbc);
            assertThat(rows(jdbc)).hasSize(PlatformSchemaFixture.BASELINE_PLATFORM_TABLE_COUNT);
            assertThat(rows(jdbc).values()).allSatisfy(value -> assertThat(value).isEmpty());
            var structure = structure(jdbc);
            assertThat(structure.get("views")).hasSize(1);
            var seed = Flyway.configure().dataSource(source).locations("classpath:db/migration")
                    .target("20261117102501").load();
            assertThat(seed.migrate().migrationsExecuted).isEqualTo(1);
            assertNoPhysicalForeignKeys(jdbc);
            assertThat(structure(jdbc)).isEqualTo(structure);
            assertThat(rows(jdbc).values().stream().mapToInt(List::size).sum()).isEqualTo(409);
            assertThat(seed.info().pending()).isEmpty();
            for (long app : List.of(2L, 3L)) {
                PlatformSchemaFixture.seedScope(source, app, 9L);
                jdbc.update("""
                        insert into verification_grant(id,tenant_id,source_app_id,grant_type,parent_grant_id,purpose,
                            grant_code_hash,scopes,status,expires_at,issued_by_type,issued_by_id,created_at,updated_at,version_no)
                        values (?,9,?,'ENTRY',null,'REENTRY_TEST',?,'["verification:grant:derive"]','ACTIVE',
                            now()+interval '1 hour','SYS_USER','31',now(),now(),0)
                        """, 100 + app, app, "entry-" + app);
                jdbc.update("""
                        insert into verification_grant(id,tenant_id,source_app_id,grant_type,parent_grant_id,purpose,
                            grant_code_hash,scopes,status,expires_at,issued_by_type,issued_by_id,created_at,updated_at,version_no)
                        values (?,9,?,'SESSION',?,'REENTRY_TEST',?,'["test:read"]','ACTIVE',
                            now()+interval '1 hour','GRANT',?,now(),now(),0)
                        """, 200 + app, app, 100 + app, "session-" + app, Long.toString(100 + app));
            }
            var rows = rows(jdbc);
            var history = jdbc.queryForList("""
                    select version,script,checksum,success from flyway_schema_history order by installed_rank
                    """);
            seed.validate();
            assertThat(seed.migrate().migrationsExecuted).isZero();
            assertNoPhysicalForeignKeys(jdbc);
            assertThat(rows(jdbc)).isEqualTo(rows);
            assertThat(structure(jdbc)).isEqualTo(structure);
            assertThat(jdbc.queryForList("""
                    select version,script,checksum,success from flyway_schema_history order by installed_rank
                    """)).isEqualTo(history);
        }
    }

    private static void assertNoPhysicalForeignKeys(JdbcTemplate jdbc) {
        assertThat(foreignKeys(jdbc)).as("physical foreign keys in the application schema").isEmpty();
    }

    private static List<String> foreignKeys(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select r.relname || '.' || c.conname from pg_constraint c
                join pg_class r on r.oid=c.conrelid join pg_namespace n on n.oid=r.relnamespace
                where n.nspname=current_schema() and c.contype='f' order by r.relname,c.conname
                """, String.class);
    }

    private static Map<String, List<String>> rows(JdbcTemplate jdbc) {
        var rows = new LinkedHashMap<String, List<String>>();
        for (String table : jdbc.queryForList("""
                select tablename from pg_tables where schemaname=current_schema()
                and tablename <> 'flyway_schema_history' order by tablename
                """, String.class)) {
            rows.put(table, jdbc.queryForList("select row_to_json(t)::text from \""
                    + table.replace("\"", "\"\"") + "\" t order by row_to_json(t)::text", String.class));
        }
        return rows;
    }

    private static Map<String, List<String>> structure(JdbcTemplate jdbc) {
        return Map.of(
                "constraints", jdbc.queryForList("""
                        select r.relname || ':' || c.conname || ':' || pg_get_constraintdef(c.oid)
                        from pg_constraint c join pg_class r on r.oid=c.conrelid
                        join pg_namespace n on n.oid=r.relnamespace
                        where n.nspname=current_schema() and c.contype<>'f'
                            and r.relname<>'flyway_schema_history' order by r.relname,c.conname
                        """, String.class),
                "indexes", jdbc.queryForList("""
                        select indexdef from pg_indexes where schemaname=current_schema()
                            and tablename<>'flyway_schema_history' order by tablename,indexname
                        """, String.class),
                "columns", jdbc.queryForList("""
                        select table_name || ':' || column_name || ':' || data_type || ':' || is_nullable
                            || ':' || coalesce(column_default,'') from information_schema.columns
                        where table_schema=current_schema() and table_name<>'flyway_schema_history'
                        order by table_name,ordinal_position
                        """, String.class),
                "views", jdbc.queryForList("""
                        select viewname || ':' || definition from pg_views where schemaname=current_schema()
                        order by viewname
                        """, String.class),
                "triggers", jdbc.queryForList("""
                        select pg_get_triggerdef(t.oid) from pg_trigger t
                        join pg_class r on r.oid=t.tgrelid join pg_namespace n on n.oid=r.relnamespace
                        where n.nspname=current_schema() and not t.tgisinternal
                        order by r.relname,t.tgname
                        """, String.class));
    }
}
