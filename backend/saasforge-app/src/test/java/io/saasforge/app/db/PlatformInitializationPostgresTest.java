package io.saasforge.app.db;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformInitializationPostgresTest {
    private static final Map<String, Integer> PLATFORM_ROWS = Map.ofEntries(
            Map.entry("sys_app", 1), Map.entry("sys_app_client", 1),
            Map.entry("credential_adoption_batch", 19), Map.entry("sys_tenant", 1), Map.entry("sys_tenant_app", 1),
            Map.entry("sys_user", 1), Map.entry("sys_user_login_identifier", 1),
            Map.entry("sys_user_tenant", 1), Map.entry("sys_user_role", 1),
            Map.entry("sys_org_unit", 1), Map.entry("sys_org_member", 1),
            Map.entry("sys_role", 1), Map.entry("sys_permission", 384), Map.entry("sys_menu", 10));

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void flywayAndSharedFixtureCreateOnlyTheCurrentPlatformDirectory(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            var available = Arrays.asList(flyway.info().pending());
            assertThat(available).extracting(info -> info.getScript())
                    .startsWith("V20261117102500__initialize_platform.sql", "V20261117102501__seed_platform.sql");
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(available.size());
            assertThat(flyway.info().pending()).isEmpty();
            assertThat(flyway.info().current().getVersion()).isEqualTo(available.getLast().getVersion());
            assertThat(jdbc.queryForObject("""
                    select pg_get_constraintdef(oid) from pg_constraint
                    where conrelid='credential'::regclass and conname='ck_credential_material_kind'
                    """, String.class)).contains("AES_256_GCM_KEY");
            assertThat(jdbc.queryForObject("""
                    select pg_get_constraintdef(oid) from pg_constraint
                    where conrelid='credential_binding'::regclass and conname='ck_credential_binding_native_crypto_target'
                    """, String.class)).contains("NATIVE_RSA_SHA256", "NATIVE_AES_256_GCM", "NATIVE_PROVIDER");
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertMinimalDirectory(jdbc);
            // Module integration tests must use the same complete initialization as the application.
            jdbc.execute("drop schema public cascade");
            jdbc.execute("create schema public");
            PlatformSchemaFixture.initialize(source);
            assertMinimalDirectory(jdbc);
        }
    }

    @Test
    void rejectsFlywayHistoryFromRetiredBaselineWithoutChangingIt(@TempDir Path retiredMigrations) throws Exception {
        Files.writeString(retiredMigrations.resolve("V20261001000000__retired_fixture.sql"),
                "create table retired_fixture (id bigint primary key);");
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var retired = Flyway.configure().dataSource(source).locations("filesystem:" + retiredMigrations).load();
            assertThat(retired.migrate().migrationsExecuted).isOne();
            var history = jdbc.queryForList("select * from flyway_schema_history order by installed_rank");

            var current = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            assertThatThrownBy(current::migrate).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("Detected applied migration not resolved locally")
                    .hasMessageContaining("20261001000000");
            assertThat(jdbc.queryForList("select * from flyway_schema_history order by installed_rank")).isEqualTo(history);
            assertThat(jdbc.queryForList("""
                    select tablename from pg_tables where schemaname='public' order by tablename
                    """, String.class)).containsExactly("flyway_schema_history", "retired_fixture");
        }
    }

    @Test
    void currentJdbcReferenceRejectsDuplicateSecretsAndExternalRevisionCanStoreThem() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).load().migrate();
            jdbc.update("""
                    insert into exchange_data_source_config_revision (
                        id, app_id, data_source_id, data_source_version_id, data_source_version_digest, metadata_scope,
                        current_reference, connection_snapshot, configuration_identity_digest, secret_ciphertext,
                        secret_iv, secret_key_version, created_by, created_at, revoked_at
                    ) values
                        (701, 11, 801, 901, repeat('a',64), 'APP', true, '{"jdbcUrl":"jdbc:postgresql://db/app"}',
                         repeat('b',64), null, null, null, 71, now(), now()),
                        (702, 22, 802, 902, repeat('c',64), 'APP', false, '{"jdbcUrl":"jdbc:postgresql://db/external"}',
                         repeat('d',64), 'external-envelope', 'external-iv', 'v2', 72, now(), null)
                    """);
            assertThat(jdbc.queryForMap("""
                    select secret_ciphertext, secret_iv, secret_key_version
                    from exchange_data_source_config_revision where app_id=22 and id=702
                    """)).containsEntry("secret_ciphertext", "external-envelope").containsEntry("secret_iv", "external-iv")
                    .containsEntry("secret_key_version", "v2");
            assertThat(jdbc.queryForObject("""
                    select count(*) from exchange_data_source_config_revision where current_reference
                        and secret_ciphertext is null and secret_iv is null and secret_key_version is null
                    """, Long.class)).isEqualTo(1L);
            assertThatThrownBy(() -> jdbc.update("""
                    update exchange_data_source_config_revision
                    set secret_ciphertext='duplicate', secret_iv='iv', secret_key_version='v1'
                    where app_id=11 and id=701
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }

    @Test
    void ocrRetryDispositionIsOptionalAndOnlyPositiveAttemptsBelongToRequestLeases() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            jdbc.update("""
                    insert into file_parse_resource_lease(id,pool_id,tenant_id,source_app_id,request_id,owner_type,owner_id,
                        async_job_id,call_identity,lease_token,deadline,lease_until,state,execution_ref,admitted_at,outcome_unknown)
                    values (710,700,1,1,701,'REQUEST',701,702,'ocr-region:703:704','old-unknown',
                                now()+interval '1 second',now()+interval '2 seconds','EXPIRED','old:job:702',now(),true),
                           (711,700,1,1,701,'REQUEST',701,702,'ocr-region:703:705','old-released',
                                now()+interval '1 second',now()+interval '2 seconds','RELEASED','old:job:702',now(),false),
                           (712,700,1,1,null,'DEBUG_RUN',703,702,'ocr-region:703:706','debug-run',
                                now()+interval '1 second',now()+interval '2 seconds','ACTIVE','debug:job:702',now(),false)
                    """);
            assertThat(jdbc.queryForObject("""
                    select count(*) from file_parse_resource_lease where ocr_retry_attempt is null
                    """, Integer.class)).isEqualTo(3);
            assertThatThrownBy(() -> jdbc.update("update file_parse_resource_lease set ocr_retry_attempt=0 where id=710"))
                    .hasMessageContaining("ck_file_parse_resource_ocr_retry_attempt");
            assertThatThrownBy(() -> jdbc.update("update file_parse_resource_lease set ocr_retry_attempt=1 where id=712"))
                    .hasMessageContaining("ck_file_parse_resource_ocr_retry_attempt");
            jdbc.update("update file_parse_resource_lease set ocr_retry_attempt=1 where id=710");
            assertThat(jdbc.queryForObject("""
                    select ocr_retry_attempt from file_parse_resource_lease where id=710 and tenant_id=1 and source_app_id=1
                    """, Integer.class)).isOne();
        }
    }

    @Test
    void workflowHeaderWitnessAllowsOmittedObservationAndRejectsInvalidTimings() {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            jdbc.update("""
                    insert into workflow_http_job(source_app_id,tenant_id,job_id,workflow_instance_id,node_run_id,
                        node_attempt_id,fence,subscription_id,profile_id,profile_version,request_digest,deadline_at,dispatched_at,settled_at)
                    values (1,1,920,921,922,923,1,924,925,0,'sha256:'||repeat('a',64),now()+interval '1 second',now(),null),
                           (2,1,930,931,932,933,1,934,935,0,'sha256:'||repeat('b',64),now()+interval '1 second',now(),now())
                    """);
            assertThat(jdbc.queryForList("""
                    select source_app_id from workflow_http_job
                    where response_status_code is null and response_headers_at is null order by job_id
                    """, Long.class)).containsExactly(1L, 2L);
            assertThatThrownBy(() -> jdbc.update("update workflow_http_job set response_headers_at=dispatched_at where job_id=920"))
                    .hasMessageContaining("ck_workflow_http_response_headers");
            assertThatThrownBy(() -> jdbc.update("""
                    update workflow_http_job set response_status_code=202,response_headers_at=deadline_at where job_id=920
                    """)).hasMessageContaining("ck_workflow_http_response_headers");
            jdbc.update("""
                    update workflow_http_job set response_status_code=202,response_headers_at=dispatched_at
                    where source_app_id=1 and tenant_id=1 and job_id=920
                    """);
            assertThat(jdbc.queryForObject("""
                    select response_status_code from workflow_http_job where source_app_id=1 and tenant_id=1 and job_id=920
                    """, Integer.class)).isEqualTo(202);
        }
    }

    private static void assertMinimalDirectory(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint c join pg_namespace n on n.oid=c.connamespace
                where n.nspname=current_schema() and c.contype='f'
                """, Integer.class)).isZero();
        var tables = jdbc.queryForList("""
                select tablename from pg_tables where schemaname='public'
                    and tablename <> 'flyway_schema_history' order by tablename
                """, String.class);
        assertThat(tables).hasSize(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT)
                .contains("ocr_native_provider_registration", "ocr_native_provider_dispatch",
                "ocr_native_provider_app_grant", "ocr_native_provider_management_action",
                "ocr_native_provider_effect_pin", "ocr_native_provider_result");
        assertThat(jdbc.queryForObject("select to_regclass('public.notification_wrapped_sms_credential_binding')::text", String.class))
                .isNull();
        assertThat(jdbc.queryForObject("select count(*) from credential_adoption_batch where batch_code='NOTIFICATION_WRAPPED_SMS'", Integer.class))
                .isZero();
        int totalRows = 0;
        for (String table : tables) {
            int rows = jdbc.queryForObject("select count(*) from public.\"" + table + "\"", Integer.class);
            assertThat(rows)
                    .as("initial rows in %s", table).isEqualTo(PLATFORM_ROWS.getOrDefault(table, 0));
            totalRows += rows;
        }
        assertThat(jdbc.queryForList("""
                select batch_code from credential_adoption_batch
                where execution_scope='PLATFORM' and state='VERIFIED_EMPTY' and source_count=0
                    and stage_execution_reference='credential-adoption:migration:V20261117102501'
                order by batch_code
                """, String.class)).containsExactly(
                "AGENT_MCP", "ESIGNBAO_PROVIDER", "EXCHANGE_JDBC", "EXCHANGE_JDBC_REJECTED",
                "FILE_PARSE_DELIVERY", "FILE_STORAGE_TARGET", "HTTP_PROVIDER", "IM_HTTP", "MANAGED_FUNCTION",
                "MESSAGING_KAFKA", "MESSAGING_ROCKET_RABBIT", "METADATA_RELEASE_TARGET", "NOTIFICATION_DINGTALK_ROBOT",
                "NOTIFICATION_SMTP", "NOTIFICATION_TENCENT_SMS", "OCR_NATIVE_PROVIDER",
                "OCR_SIGNED_PROVIDER", "SANDBOX_CONTROL", "WECHAT_PAYMENT_MERCHANT");
        assertThat(totalRows).as("initial platform and empty-source readiness rows").isEqualTo(424);
        assertThat(jdbc.queryForMap("select status,password_hash from sys_user where username='admin'"))
                .containsEntry("status", "DISABLED").containsEntry("password_hash", "!INITIALIZATION_REQUIRED");
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_permission
                where version_no <> 0
                    or created_by_type is distinct from 'SYSTEM' or created_by_id is not null
                    or updated_by_type is distinct from 'SYSTEM' or updated_by_id is not null
                    or created_execution_reference is distinct from
                        case when permission_code in ('agent:skill:security-retire', 'agent:skill:delete')
                            then 'migration:V20261212182358'
                            when resource_code in ('agent:definition','agent:skill','agent:capability','agent:mcp')
                                and action_code in ('enable','disable') then 'migration:V20261212193800'
                            when permission_code in ('agent:definition:security-retire', 'agent:capability:security-retire',
                                    'agent:definition:delete', 'agent:capability:delete', 'agent:definition:unbind', 'agent:mcp:delete')
                                then 'migration:V20261212212337'
                            else 'migration:V20261117102501' end
                    or updated_execution_reference is distinct from created_execution_reference
                    or updated_at is distinct from created_at
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where resource_code='http-client:profile'
                """, String.class)).containsExactlyInAnyOrder("http-client:profile:read", "http-client:profile:write",
                "http-client:profile:private-network", "http-client:profile:*");
    }
}
