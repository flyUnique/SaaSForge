package io.saasforge.app.iam.persistence;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncItemMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncRunMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisDirectorySyncRunRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalDingtalkSchemaPostgresTest {

    @Test
    void mapsExistingRowsFromExplicitDirectoryTenantRelations() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").target("20261222192300").load().migrate();
            PlatformSchemaFixture.seedScope(source, 2L, 2L);
            insertRun(jdbc, 9101L, 2L, 2L);
            jdbc.update("""
                    insert into sys_user_external_identity
                        (id,user_id,source_code,enterprise_namespace,external_user_uuid,ding_user_id,union_id,
                         status,binding_status,maintenance_mode,last_sync_run_id,
                         created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,
                         created_at,updated_at,version_no,authentication_version)
                    values (701,null,'employees','company-a','-701',null,null,'ACTIVE','UNBOUND','DIRECTORY_MANAGED',9101,
                            'SYSTEM','migration:test','SYSTEM','migration:test',now(),now(),0,0)
                    """);
            jdbc.update("""
                    insert into auth_external_login_attempt
                        (id,source_app_id,client_code,source_code,enterprise_namespace,attempt_code,challenge_digest,
                         status,request_reference,requested_at,expires_at,external_identity_id,verified_user_id,
                         verified_at,token_expires_at,exchange_digest,exchange_expires_at,verified_authentication_version,version_no)
                    values (702,2,'platform-admin-web','employees','company-a',?,?,
                            'TOKEN_VERIFIED','migration:test',now(),now()+interval '10 minutes',701,1,
                            now(),now()+interval '5 minutes',?,now()+interval '60 seconds',1,1)
                    """, "A".repeat(43), "b".repeat(64), "c".repeat(64));

            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();

            assertThat(jdbc.queryForObject("select tenant_id from sys_user_external_identity where id=701", Long.class))
                    .isEqualTo(2L);
            assertThat(jdbc.queryForObject("select tenant_id from auth_external_login_attempt where id=702", Long.class))
                    .isEqualTo(2L);
            assertThat(jdbc.queryForObject("select column_default from information_schema.columns "
                    + "where table_name='sys_user_external_identity' and column_name='tenant_id'", String.class)).isNull();
        }
    }

    @Test
    void abortsWhenExistingRowsHaveNoExplicitTenantMapping() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").target("20261222192300").load().migrate();
            jdbc.update("""
                    insert into sys_user_external_identity
                        (id,user_id,source_code,enterprise_namespace,external_user_uuid,ding_user_id,union_id,
                         status,binding_status,maintenance_mode,last_sync_run_id,
                         created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,
                         created_at,updated_at,version_no,authentication_version)
                    values (703,null,'employees','company-a','-703',null,null,'ACTIVE','UNBOUND','AUTHENTICATION_ONLY',null,
                            'SYSTEM','migration:test','SYSTEM','migration:test',now(),now(),0,0)
                    """);

            assertThatThrownBy(() -> Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate())
                    .hasStackTraceContaining("TENANT_MAPPING_REQUIRED");
        }
    }

    @Test
    void abortsAndRollsBackWhenExistingTenantMappingsConflict() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").target("20261222192300").load().migrate();
            PlatformSchemaFixture.seedScope(source, 2L, 2L);
            insertRun(jdbc, 9102L, 2L, 2L);
            jdbc.update("""
                    insert into sys_user_external_identity
                        (id,user_id,source_code,enterprise_namespace,external_user_uuid,ding_user_id,union_id,
                         status,binding_status,maintenance_mode,last_sync_run_id,
                         bound_by_type,bound_execution_reference,bound_at,
                         created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,
                         created_at,updated_at,version_no,authentication_version)
                    values (704,1,'employees','company-a','-704',null,null,'ACTIVE','BOUND','DIRECTORY_MANAGED',9102,
                            'SYSTEM','migration:test',now(),'SYSTEM','migration:test','SYSTEM','migration:test',now(),now(),0,0)
                    """);

            assertThatThrownBy(() -> Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate())
                    .hasStackTraceContaining("TENANT_MAPPING_REQUIRED")
                    .hasStackTraceContaining("conflicting_identity_mappings=1");
            assertThat(jdbc.queryForObject("select count(*) from information_schema.columns "
                    + "where table_name='sys_user_external_identity' and column_name='tenant_id'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sys_user_external_identity where id=704", Integer.class))
                    .isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshSchemaRequiresTrustedUserCreationAndProtectsSeedProvenance(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            var jdbc = new JdbcTemplate(source);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into sys_user(id,user_type,username,password_hash,status,mfa_enabled,created_at,updated_at)
                    values (99,'INTERNAL','unknown-author','hash','ACTIVE',false,now(),now())
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("select count(*) from sys_user where id=99", Integer.class)).isZero();
            assertThatThrownBy(() -> jdbc.update("""
                    update sys_user set created_execution_reference='bootstrap:forged',version_no=version_no+1 where id=1
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForMap("""
                    select created_by_type,created_by_id,created_execution_reference,version_no from sys_user where id=1
                    """)).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                    .containsEntry("created_execution_reference", "migration:V20261117102501")
                    .containsEntry("version_no", 0L);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void enforcesTenantScopedIdentityAndAuditedUserContracts(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            flyway.migrate();
            assertThat(jdbc.queryForObject("select to_regclass('public.sys_user_external_identity')::text", String.class))
                    .isEqualTo("sys_user_external_identity");
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            assertThat(jdbc.queryForMap("""
                    select created_by_type,created_by_id,created_execution_reference from sys_user where id=1
                    """)).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                    .containsEntry("created_execution_reference", "migration:V20261117102501");
            long membershipCount = count(jdbc, "sys_user_tenant");
            long roleCount = count(jdbc, "sys_user_role");
            insertUser(jdbc, 201, null, "sync:test-fixture");
            assertThat(jdbc.queryForObject("select password_hash from sys_user where id=201", String.class)).isNull();
            assertThatThrownBy(() -> insertUser(jdbc, 202, 0L, "sync:test-fixture"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insertUser(jdbc, 202, null, null))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    update sys_user set created_by_type='SYS_USER',created_by_id=null where id=201
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    update sys_user set status='DISABLED' where id=201
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            jdbc.update("""
                    update sys_user set mobile=null,status='DISABLED',version_no=version_no+1,
                        updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null,updated_at=now()
                    where id=201 and version_no=0
                    """);
            assertThat(jdbc.update("""
                    update sys_user set status='ACTIVE',version_no=version_no+1,updated_at=now()
                    where id=201 and version_no=0
                    """)).isZero();
            assertThat(jdbc.queryForObject("select status from sys_user where id=201", String.class)).isEqualTo("DISABLED");

            insertIdentity(jdbc, 301, 1L, "source-a", "company-a", "-101");
            insertIdentity(jdbc, 302, 1L, "source-a", "company-b", "-101");
            insertIdentity(jdbc, 303, 1L, "source-b", "company-a", "-101");
            insertIdentity(jdbc, 304, 2L, "source-a", "company-a", "-101");
            assertThatThrownBy(() -> insertIdentity(jdbc, 305, 1L, "source-a", "company-a", "-101"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insertIdentity(jdbc, 306, 1L, "source-a", "company-a", "-0101"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("select count(*) from sys_user_external_identity", Integer.class)).isEqualTo(4);
            assertThat(count(jdbc, "sys_user_tenant")).isEqualTo(membershipCount);
            assertThat(count(jdbc, "sys_user_role")).isEqualTo(roleCount);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void scopesRunAndItemReadsAndProtectsImmutableItemsAndBrowserAttemptConsumption(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            PlatformSchemaFixture.seedScope(source, 2L, 2L);
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("select to_regclass('public.iam_user_directory_sync_run')::text", String.class))
                    .isEqualTo("iam_user_directory_sync_run");
            insertRun(jdbc, 401, 1L, 1L);
            insertRun(jdbc, 402, 2L, 2L);
            assertThatThrownBy(() -> insertRun(jdbc, 403, null, 1L))
                    .isInstanceOf(DataIntegrityViolationException.class);
            insertItem(jdbc, 501, 401, 1L, 1L);
            insertItem(jdbc, 502, 402, 2L, 2L);
            var runs = directoryRuns(source);
            assertThat(runs.findScoped(1L, 1L, 401L)).isPresent();
            assertThat(runs.findScoped(2L, 2L, 402L)).isPresent();
            assertThat(runs.findScoped(2L, 1L, 401L)).isEmpty();
            assertThat(runs.findScoped(1L, 2L, 401L)).isEmpty();
            assertThat(runs.pageItemsScoped(1L, 1L, 401L, 0, 10).total()).isEqualTo(1);
            assertThat(runs.pageItemsScoped(2L, 2L, 402L, 0, 10).total()).isEqualTo(1);
            assertThat(runs.pageItemsScoped(2L, 1L, 401L, 0, 10).total()).isZero();
            assertThat(runs.pageItemsScoped(1L, 2L, 401L, 0, 10).total()).isZero();
            assertThat(runs.pageItemsScoped(1L, 1L, 402L, 0, 10).total()).isZero();
            assertThatThrownBy(() -> jdbc.update("update iam_user_directory_sync_item set outcome='FAILED' where id=501"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            insertIdentity(jdbc, 301, 1L, "source-a", "company-a", "-101");
            jdbc.update("""
                    update sys_user_external_identity set user_id=1,binding_status='BOUND',
                        bound_by_type='SYS_USER',bound_by_id=1,bound_execution_reference=null,bound_at=now(),
                        updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null,
                        updated_at=now(),version_no=version_no+1,authentication_version=authentication_version+1 where id=301
                    """);
            jdbc.update("""
                    insert into auth_external_login_attempt
                        (id,source_app_id,client_code,source_code,enterprise_namespace,attempt_code,challenge_digest,
                         tenant_id,status,request_reference,requested_at,expires_at,version_no)
                    values (601,1,'platform-admin-web','source-a','company-a',?,?,1,'CREATED','login:test-fixture',
                            now(),now()+interval '10 minutes',0)
                    """, "a".repeat(43), "b".repeat(64));
            assertThat(jdbc.queryForObject("""
                    select count(*) from information_schema.columns
                    where table_name='auth_external_login_attempt' and column_name='tenant_id'
                    """, Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    select count(*) from information_schema.columns
                    where table_name='auth_external_login_attempt' and column_name in ('access_token','token')
                    """, Integer.class)).isZero();
            assertThatThrownBy(() -> jdbc.update("""
                    update auth_external_login_attempt set client_code='other-client',version_no=version_no+1 where id=601
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    update auth_external_login_attempt set expires_at=requested_at+interval '11 minutes',
                        version_no=version_no+1 where id=601
                    """)).isInstanceOf(DataIntegrityViolationException.class);
            // A normalized identity and exp are stored after verification; never the original token.
            jdbc.update("""
                    update auth_external_login_attempt set status='TOKEN_VERIFIED',external_identity_id=301,verified_user_id=1,verified_authentication_version=1,
                        token_expires_at=now()+interval '5 minutes',exchange_digest=?,
                        exchange_expires_at=now()+interval '60 seconds',verified_at=now(),version_no=version_no+1
                    where id=601 and status='CREATED'
                    """, "c".repeat(64));
            assertThat(jdbc.update("""
                    update auth_external_login_attempt set status='CONSUMED',consumed_at=now(),version_no=version_no+1
                    where id=601 and status='TOKEN_VERIFIED' and version_no=1
                    """)).isEqualTo(1);
            assertThat(jdbc.update("""
                    update auth_external_login_attempt set status='CONSUMED',consumed_at=now(),version_no=version_no+1
                    where id=601 and status='TOKEN_VERIFIED' and version_no=1
                    """)).isZero();
            assertThatThrownBy(() -> jdbc.update("""
                    update auth_external_login_attempt set status='CREATED',version_no=version_no+1 where id=601
                    """)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    private static MybatisDirectorySyncRunRepository directoryRuns(DriverManagerDataSource source) throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(DirectorySyncRunMapper.class);
        configuration.addMapper(DirectorySyncItemMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var sessions = new SqlSessionTemplate(factory.getObject());
        return new MybatisDirectorySyncRunRepository(sessions.getMapper(DirectorySyncRunMapper.class),
                sessions.getMapper(DirectorySyncItemMapper.class));
    }

    private static void insertUser(JdbcTemplate jdbc, long id, Long actorId, String reference) {
        jdbc.update("""
                insert into sys_user (id,user_type,username,password_hash,status,mfa_enabled,created_at,updated_at,
                    created_by_type,created_by_id,created_execution_reference,
                    updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?,'INTERNAL',?,null,'ACTIVE',false,now(),now(),'SYSTEM',?,?,'SYSTEM',?,?,0)
                """, id, "directory-test-" + id, actorId, reference, actorId, reference);
    }

    private static void insertIdentity(JdbcTemplate jdbc, long id, long tenantId, String source, String namespace, String uuid) {
        jdbc.update("""
                insert into sys_user_external_identity
                    (id,tenant_id,source_code,enterprise_namespace,external_user_uuid,binding_status,maintenance_mode,status,
                     created_by_type,created_by_id,created_execution_reference,
                     updated_by_type,updated_by_id,updated_execution_reference,created_at,updated_at,version_no,authentication_version)
                values (?,?,?,?,?,'UNBOUND','AUTHENTICATION_ONLY','ACTIVE',
                        'SYSTEM',null,'sync:test-fixture','SYSTEM',null,'sync:test-fixture',now(),now(),0,0)
                """, id, tenantId, source, namespace, uuid);
    }

    private static void insertRun(JdbcTemplate jdbc, long id, Long appId, Long tenantId) {
        jdbc.update("""
                insert into iam_user_directory_sync_run
                    (id,source_code,enterprise_namespace,source_app_id,tenant_id,request_key,
                     requested_by_type,requested_by_id,requested_execution_reference,requested_at,
                     status,attempt,scan_complete,processed_count,created_count,updated_count,unchanged_count,
                     departed_count,conflict_count,failed_count,fence_no,version_no)
                values (?,'source-a','company-a',?,?,?,'SYS_USER',1,null,now(),'QUEUED',0,false,0,0,0,0,0,0,0,0,0)
                """, id, appId, tenantId, "request-" + id);
    }

    private static void insertItem(JdbcTemplate jdbc, long id, long runId, Long appId, Long tenantId) {
        jdbc.update("""
                insert into iam_user_directory_sync_item
                    (id,run_id,source_app_id,tenant_id,source_code,enterprise_namespace,attempt,page_no,item_position,
                     external_user_uuid,outcome,actor_type,actor_id,execution_reference,occurred_at)
                values (?,?,?,?,'source-a','company-a',1,1,1,'-101','UNCHANGED',
                        'SYSTEM',null,'sync:test-fixture',now())
                """, id, runId, appId, tenantId);
    }

    private static long count(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }
}
