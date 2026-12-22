package io.saasforge.app.db;

import io.saasforge.testsupport.PlatformSchemaFixture;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ScopeContractSchemaPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
            System.getProperty("saasforge.scopeTest.postgresImage", "postgres:16-alpine"));
    private static final List<String> OWNER_TABLES = List.of("cache_policy", "cache_policy_scope_revision",
            "exchange_data_source", "exchange_query", "exchange_template", "exchange_data_source_config_revision",
            "managed_function_route", "metadata_publication_head", "metadata_resource_head", "metadata_resource_revision",
            "sandbox_profile", "sandbox_provider_route", "sandbox_template");
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetSchema() {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
    }

    @Test
    void freshBaselineHasExactOwnershipColumnsAndNoImplicitOwnerDefaults() throws Exception {
        var flyway = current();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.tables where table_schema='public'
                    and table_type='BASE TABLE' and table_name<>'flyway_schema_history'
                """, Integer.class)).isEqualTo(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT);
        for (String table : OWNER_TABLES) {
            assertThat(columns(table)).contains("metadata_scope").doesNotContain("scope", "resource_scope");
        }
        assertThat(columns("audit_log")).contains("source_app_id").doesNotContain("app_id");
        assertThat(columns("external_site_account")).contains("app_id");
        assertThat(columns("external_auth_challenge")).contains("source_app_id");
        assertThat(jdbc.queryForObject("""
                select column_default from information_schema.columns where table_schema='public'
                    and table_name='scheduled_task_definition' and column_name='metadata_scope'
                """, String.class)).isNull();
        assertThat(jdbc.queryForList("""
                select column_default from information_schema.columns where table_schema='public'
                    and column_name in ('app_id','source_app_id') and column_default is not null
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("""
                select indexname from pg_indexes where schemaname='public'
                    and indexname in ('uk_exchange_data_source_app_code','uk_exchange_query_app_code','uk_exchange_template_app_code')
                """, String.class)).hasSize(3);
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void exactNamespacesRejectInvalidOwnersAndKeepAppSharedCodeIsolation() throws Exception {
        migrateAndSeed();
        for (String table : List.of("exchange_data_source", "exchange_query", "exchange_template")) {
            String code = table.equals("exchange_data_source") ? "data_source_code" : table.equals("exchange_query") ? "query_code" : "template_code";
            String direction = table.equals("exchange_template") ? ",direction" : "";
            String value = table.equals("exchange_template") ? ",'IMPORT'" : "";
            String sql = "insert into " + table + "(id,app_id,metadata_scope,tenant_id," + code
                    + ",created_at,updated_at" + direction + ") values(?,?,?,?,?,now(),now()" + value + ")";
            jdbc.update(sql, 101L, 2L, "APP", null, "same");
            jdbc.update(sql, 102L, 3L, "APP", null, "same");
            jdbc.update(sql, 103L, 2L, "TENANT", 9L, "same");
            jdbc.update(sql, 104L, 2L, "TENANT", 10L, "same");
            assertThatThrownBy(() -> jdbc.update(sql, 105L, 2L, "APP", null, "same")).hasMessageContaining("duplicate");
            for (Object[] owner : List.of(new Object[]{2L, "PLATFORM", null}, new Object[]{2L, "GLOBAL", null},
                    new Object[]{2L, "APP", 9L}, new Object[]{2L, "TENANT", null},
                    new Object[]{2L, "TENANT", 0L}, new Object[]{2L, "TENANT", -1L}, new Object[]{0L, "APP", null})) {
                assertThatThrownBy(() -> jdbc.update(sql, 106L, owner[0], owner[1], owner[2], "invalid"))
                        .hasMessageContaining("constraint");
            }
        }
        String revision = "insert into cache_policy_scope_revision(id,metadata_scope,app_id,revision) values(?,?,?,0)";
        jdbc.update(revision, 1L, "GLOBAL", null);
        jdbc.update(revision, 2L, "APP", 2L);
        for (Object[] owner : List.of(new Object[]{"GLOBAL", 2L}, new Object[]{"APP", null},
                new Object[]{"APP", 0L}, new Object[]{"APP", -1L}, new Object[]{"TENANT", 2L})) {
            assertThatThrownBy(() -> jdbc.update(revision, 3L, owner[0], owner[1])).hasMessageContaining("constraint");
        }
        String head = "insert into metadata_resource_head(id,metadata_scope,app_id,tenant_id,resource_type,resource_key,version_no) values(?,?,?,?, 'CONFIG','one',0)";
        jdbc.update(head, 301L, "GLOBAL", null, null);
        jdbc.update(head, 302L, "APP", 2L, null);
        jdbc.update(head, 303L, "TENANT", 2L, 9L);
        for (Object[] owner : List.of(new Object[]{"GLOBAL", 2L, null}, new Object[]{"APP", null, null},
                new Object[]{"APP", 2L, 9L}, new Object[]{"TENANT", 2L, 0L}, new Object[]{"TENANT", -1L, 9L})) {
            assertThatThrownBy(() -> jdbc.update(head, 304L, owner[0], owner[1], owner[2])).hasMessageContaining("constraint");
        }
    }

    @Test
    void challengeAcceptedIdentityIsImmutableWhileHistoryHasIndependentLifetime() throws Exception {
        migrateAndSeed();
        account(501L, 2L, 9L);
        job(601L, 2L, 9L, "APP", "external-account-verify", "WAITING_INPUT", 501L, 1L);
        challenge(701L, 2L, 9L, 501L, 601L, 42L);
        for (String assignment : List.of("source_app_id=3", "tenant_id=10", "external_site_account_id=502", "job_id=602",
                "owner_id=43", "challenge_id=702", "credential_id=10502", "material_version=2",
                "account_binding_generation=2", "created_at=created_at+interval '1 second'")) {
            assertThatThrownBy(() -> jdbc.update("update external_auth_challenge set " + assignment + " where challenge_id=701"))
                    .hasMessageContaining("EXTERNAL_CHALLENGE_IDENTITY_IMMUTABLE");
        }
        assertThatThrownBy(() -> jdbc.update("update external_site_account set app_id=3 where id=501"))
                .hasMessageContaining("EXTERNAL_ACCOUNT_IDENTITY_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("update external_site_account set tenant_id=10 where id=501"))
                .hasMessageContaining("EXTERNAL_ACCOUNT_IDENTITY_IMMUTABLE");
        jdbc.update("update external_auth_challenge set status='CONSUMED' where challenge_id=701");
        jdbc.update("delete from external_site_account where id=501");
        jdbc.update("delete from async_job where job_id=601");
        jdbc.update("update external_auth_challenge set checkpoint_ciphertext=null,checkpoint_key_version=null,status='EXPIRED' where challenge_id=701");
        assertThat(jdbc.queryForObject("select source_app_id from external_auth_challenge where challenge_id=701", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select credential_id from external_auth_challenge where challenge_id=701", Long.class)).isEqualTo(10501L);
        jdbc.update("delete from external_auth_challenge where challenge_id=701");
    }

    @Test
    void publicationTriggersBindCurrentOwnerAndRejectAnotherAppsRevision() throws Exception {
        migrateAndSeed();
        for (long app : List.of(2L, 3L)) {
            long head = 900L + app * 10;
            jdbc.update("insert into metadata_resource_head(id,metadata_scope,app_id,resource_type,resource_key,version_no) values(?,'APP',?,'CONFIG','one',0)", head, app);
            jdbc.update("""
                    insert into metadata_resource_revision(id,head_id,metadata_scope,app_id,resource_type,resource_key,version_no,
                        operation,schema_version,snapshot_json,digest,changed_by,entry_app_id,entry_tenant_id,changed_at,changed_by_type)
                    values(?,?,'APP',?,'CONFIG','one',1,'CREATE',1,'{}',repeat('a',64),42,?,9,now(),'SYS_USER')
                    """, head + 1, head, app, app);
        }
        jdbc.update("""
                insert into metadata_publication_head(id,metadata_scope,app_id,resource_type,resource_key,published_revision_id,version_no)
                values(950,'APP',2,'CONFIG','one',921,1)
                """);
        jdbc.update("""
                insert into metadata_publication_action(id,head_id,metadata_revision_id,published_by,published_at,publication_version)
                values(951,950,921,42,now(),1)
                """);
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_head set published_revision_id=931 where id=950"))
                .hasMessageContaining("METADATA_PUBLICATION_REVISION_SCOPE_MISMATCH");
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_head set app_id=3 where id=950"))
                .hasMessageContaining("METADATA_PUBLICATION_IDENTITY_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_publication_action(id,head_id,metadata_revision_id,published_by,published_at,publication_version)
                values(952,950,931,42,now(),1)
                """ )).hasMessageContaining("METADATA_PUBLICATION_ACTION_SCOPE_OR_VERSION_MISMATCH");
    }

    @Test
    void scheduledDefinitionRequiresExplicitOwnerInsteadOfAnImplicitGlobalDefault() throws Exception {
        current().migrate();
        String base = """
                insert into scheduled_task_definition(id,task_code,task_name,task_source,handler_key,default_execution_mode,
                    default_schedule_type,default_fixed_delay_seconds,default_timezone,status,created_at,updated_at,
                    created_by_type,created_by_reference,updated_by_type,updated_by_reference)
                values(?,'fixture-'||?::text,'Fixture','CODE_REGISTERED','fixture','ASYNC_JOB','FIXED_DELAY',60,'Asia/Shanghai',
                    'ACTIVE',now(),now(),'SYSTEM','test:scope-contract','SYSTEM','test:scope-contract')
                """;
        assertThatThrownBy(() -> jdbc.update(base, 1002L, 1002L)).hasMessageContaining("metadata_scope");
        String explicit = base.replace("updated_by_reference)", "updated_by_reference,metadata_scope)")
                .replace("'SYSTEM','test:scope-contract')", "'SYSTEM','test:scope-contract','GLOBAL')");
        jdbc.update(explicit, 1003L, 1003L);
        assertThat(jdbc.queryForObject("select metadata_scope from scheduled_task_definition where id=1003", String.class)).isEqualTo("GLOBAL");
    }

    @Test
    void pendingChallengeRequiresTheCompleteAcceptedCredentialIdentity() throws Exception {
        migrateAndSeed();
        account(501L, 2L, 9L);
        job(601L, 2L, 9L, "APP", "external-account-verify", "WAITING_INPUT", 501L, 1L);
        String incomplete = """
                insert into external_auth_challenge(challenge_id,source_app_id,tenant_id,external_site_account_id,job_id,challenge_type,status,
                    expires_at,created_at,updated_at,owner_type,owner_id)
                values(701,2,9,501,601,'SMS_OTP','PENDING',now()+interval '10 minutes',now(),now(),'SYS_USER',42)
                """;
        assertThatThrownBy(() -> jdbc.update(incomplete)).hasMessageContaining("external_challenge_current_identity");
        challenge(701L, 2L, 9L, 501L, 601L, 42L);
        assertThat(jdbc.queryForMap("select credential_id,material_version,account_binding_generation from external_auth_challenge where challenge_id=701"))
                .containsEntry("credential_id",10501L).containsEntry("material_version",1L).containsEntry("account_binding_generation",1L);
        // Cross-resource scope/owner/job/attempt authorization and lock order are application responsibilities:
        // ManagedExternalCredentialPostgresTest covers actual two-scope admission, late callbacks and rebind serialization.
    }

    private void migrateAndSeed() throws Exception {
        current().migrate();
        PlatformSchemaFixture.seedScope(source, 2L, 9L);
        PlatformSchemaFixture.seedScope(source, 3L, 10L);
    }

    private void account(long id, long app, long tenant) {
        jdbc.update("""
                insert into external_site_account(id,app_id,tenant_id,site_code,account_alias,account_display_mask,login_id_fingerprint,
                    auth_mode,credential_id,credential_binding_id,credential_binding_generation,status,created_at,updated_at,
                    owner_type,owner_id,created_by_type,created_by_id,updated_by_type,updated_by_id)
                values(?,?,?,'fixture','fixture','***','synthetic','PASSWORD',?,?,1,
                    'ACTIVE',now(),now(),'SYS_USER',42,'SYS_USER',42,'SYS_USER',42)
                """, id, app, tenant, id+10000, id+20000);
    }

    private void job(long id, Long app, long tenant, String execution, String type, String status, long account, long credentialVersion) {
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,payload,
                    max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values(?,?,?,?,?,'external-site-account',?,'MANUAL',?,
                    jsonb_build_object('acceptanceVersion',3,'externalSiteAccountId',?::text,'credentialId',?::text,'materialVersion',?::text,'accountBindingGeneration','1'),1,now(),now(),now(),'SYS_USER',42)
                """, id, tenant, app, execution, type, Long.toString(account), status, Long.toString(account), Long.toString(account+10000), Long.toString(credentialVersion));
    }

    private void challenge(long id, long app, long tenant, long account, long job, long owner) {
        jdbc.update("""
                insert into external_auth_challenge(challenge_id,source_app_id,tenant_id,external_site_account_id,job_id,challenge_type,status,
                    expires_at,created_at,updated_at,owner_type,owner_id,credential_id,material_version,account_binding_generation)
                values(?,?,?,?,?,'SMS_OTP','PENDING',now()+interval '10 minutes',now(),now(),'SYS_USER',?,?,1,1)
                """, id, app, tenant, account, job, owner, account+10000);
    }

    private List<String> columns(String table) {
        return jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name=?", String.class, table);
    }

    private Flyway current() {
        return Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
    }

}
