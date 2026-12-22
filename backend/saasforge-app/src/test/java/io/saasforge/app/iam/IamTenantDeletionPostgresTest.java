package io.saasforge.app.iam;

import io.saasforge.app.iam.adapter.persistence.PlatformTenantDeletionGuard;
import io.saasforge.iam.application.DeleteManagedTenantCommand;
import io.saasforge.iam.application.IamTenantManagementException;
import io.saasforge.iam.application.IamTenantManagementService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ai.enabled=false",
        "saasforge.ocr.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.sandbox.maintenance.enabled=false", "saasforge.external-automation.enabled=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
class IamTenantDeletionPostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private IamTenantManagementService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTenantDeletionGuard guard;
    @Autowired private io.saasforge.app.credential.schema.CredentialAdoptionReadiness credentialAdoptionReadiness;
    @Autowired private PlatformTransactionManager transactions;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Test
    void asyncJobBlocksTenantDeletionBeforeAnyInitializationRowsAreRemoved() throws Exception {
        long tenantId = 998401L;
        seedInitialization(tenantId);
        insertJob(tenantId);
        rejectDeletion(tenantId);
        assertThat(count("sys_user_tenant", tenantId)).isEqualTo(1);
        assertThat(count("sys_role", tenantId)).isEqualTo(1);
        assertThat(count("sys_org_unit", tenantId)).isEqualTo(1);
        assertThat(count("async_job", tenantId)).isEqualTo(1);
    }

    @Test
    void refreshSessionBlocksTenantDeletionWithoutARefreshToken() throws Exception {
        long tenantId = 998402L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, tenantId);
        jdbc.update("""
                insert into auth_refresh_session(id,app_id,tenant_id,principal_type,principal_id,client_type,
                    client_code,status,absolute_expires_at,idle_expires_at,last_refreshed_at,created_at,updated_at,
                    authentication_origin)
                values (?,1,?,'SYS_USER',1,'ADMIN_WEB','platform-admin-web','ACTIVE',now()+interval '1 day',
                    now()+interval '1 day',now(),now(),now(),'NATIVE')
                """, tenantId, tenantId);
        rejectDeletion(tenantId);
        assertThat(count("auth_refresh_session", tenantId)).isEqualTo(1);
    }

    @Test
    void scopedCredentialConsumerAndExecutionReferencesEachBlockTenantDeletion() throws Exception {
        long consumerTenant = 998407L;
        long executionTenant = 998408L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, consumerTenant);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, executionTenant);
        jdbc.update("""
                insert into credential_binding(id,owner_scope,app_id,credential_id,consumer_owner_scope,consumer_app_id,
                    consumer_tenant_id,consumer_type,consumer_id,use_purpose,target_kind,target_identity,
                    authentication_scheme,policy_generation,binding_generation,consumer_policy_revision,
                    security_configuration_digest,allowed_scopes,status,version_no,bound_by_type,bound_by_id,bound_at)
                values (998407,'APP',2,998407,'TENANT',2,?,'DELETE_GUARD_FIXTURE',1,'USE','JDBC',repeat('a',64),
                    'API_KEY',1,1,1,repeat('b',64),'[]','ACTIVE',0,'SYS_USER',1,now())
                """, consumerTenant);
        jdbc.update("""
                insert into credential_use_log(id,owner_scope,credential_id,material_version,binding_id,binding_generation,
                    permit_id,consumer_owner_scope,consumer_type,consumer_id,execution_scope,source_app_id,
                    execution_tenant_id,admission_phase,outcome_code,actor_type,execution_reference,occurred_at)
                values (998408,'GLOBAL',998408,1,998408,1,998408,'GLOBAL','DELETE_GUARD_FIXTURE',2,'APP',2,?,
                    'DISPATCH_ADMITTED','CREDENTIAL_USE_ADMITTED','SYSTEM','job:tenant-deletion',now())
                """, executionTenant);
        rejectDeletion(consumerTenant);
        rejectDeletion(executionTenant);
    }

    @Test
    void deletesOnlyInitializationRowsWhileOtherTenantRuntimeRemains() throws Exception {
        long tenantId = 998403L;
        long otherTenant = 998404L;
        seedInitialization(tenantId);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, otherTenant);
        insertJob(otherTenant);
        service.deleteTenant(admin(), new DeleteManagedTenantCommand(tenantId));
        assertThat(jdbc.queryForObject("select count(*) from sys_tenant where id=?", Integer.class, tenantId)).isZero();
        for (String table : List.of("sys_user_tenant", "sys_role", "sys_org_unit", "sys_tenant_app")) {
            assertThat(count(table, tenantId)).isZero();
        }
        assertThat(count("async_job", otherTenant)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Integer.class)).isZero();
    }

    @Test
    void protectsConfiguredMcpServersAndRemovesOnlyRetiredMcpHistoryDuringTenantDeletion() throws Exception {
        long tenantId = 998410L;
        long otherTenantId = 998411L;
        seedInitialization(tenantId);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, otherTenantId);
        jdbc.update("""
                insert into mcp_server(id,metadata_scope,app_id,tenant_id,server_code,server_name,description,
                    enabled,version_no,created_by,created_at,updated_by,updated_at)
                values (?,'TENANT',1,?,'sandbox','Sandbox','',false,0,1,now(),1,now())
                """, tenantId, tenantId);
        jdbc.update("""
                insert into mcp_server_action(id,app_id,tenant_id,server_id,server_code,version_no,action,
                    enabled,tool_names,actor_id,occurred_at)
                values (?,1,?,?,'sandbox',0,'CREATE',false,'{}',1,now()),
                       (?,1,?,?,'sandbox',1,'DELETE',false,'{}',1,now())
                """, tenantId, tenantId, tenantId, otherTenantId, otherTenantId, otherTenantId);
        rejectDeletion(tenantId);
        assertThat(count("mcp_server_action", tenantId)).isOne();
        jdbc.update("delete from mcp_server where id=?", tenantId);
        service.deleteTenant(admin(), new DeleteManagedTenantCommand(tenantId));
        assertThat(count("mcp_server_action", tenantId)).isZero();
        assertThat(count("mcp_server_action", otherTenantId)).isOne();
    }

    @Test
    void credentialImportTargetOwnershipBlocksTenantDeletion() throws Exception {
        long tenantId = 998409L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, tenantId);
        jdbc.update("""
                insert into credential_import_entry(id,adoption_batch_code,adoption_attempt_id,source_owner_scope,source_kind,source_id,
                    source_revision,source_origin,source_material_version,source_authorization_sha256,target_owner_scope,
                    target_app_id,target_tenant_id,target_credential_id,target_binding_id,target_binding_generation,
                    target_consumer_type,target_consumer_id,manifest_sha256,authorized_binding,upgrade_run_reference,status,created_at)
                values (998409,'DELETE_GUARD_FIXTURE',998409,'GLOBAL','DELETE_GUARD_FIXTURE',1,
                    '1','ENCRYPTED_RECORD',1,repeat('a',64),'TENANT',2,?,1,1,1,
                    'DELETE_GUARD_FIXTURE',1,repeat('b',64),'{}','credential-adoption:tenant-deletion','IMPORTED',now())
                """, tenantId);
        rejectDeletion(tenantId);
    }

    @Test
    void applicationAssemblesGuardAndOwnershipCatalogMatchesEveryPlatformTable() throws Exception {
        assertThat(AopUtils.isAopProxy(service)).isTrue();
        assertThat(guard).isNotNull();
        assertThat(credentialAdoptionReadiness.status("UNREGISTERED_PROVIDER", "20261109132231", false))
                .isEqualTo(io.saasforge.app.credential.schema.CredentialAdoptionReadiness.Status.MISSING);
        Set<String> declared;
        try (var input = new ClassPathResource("db/platform-owned-tables.txt").getInputStream()) {
            declared = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).collect(Collectors.toSet());
        }
        var actual = jdbc.queryForList("""
                select tablename from pg_catalog.pg_tables
                where schemaname=current_schema() and tablename <> 'flyway_schema_history'
                """, String.class);
        assertThat(actual).hasSize(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT).containsExactlyInAnyOrderElementsOf(declared);
    }

    @Test
    void guardRequiresOwningTransactionAndDoesNotQueryIndependentBusinessTables() {
        assertThatThrownBy(() -> guard.requireDeletable(998405L)).isInstanceOf(IllegalStateException.class);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("create schema tenant_guard_probe");
            jdbc.execute("set local search_path to tenant_guard_probe");
            jdbc.execute("create table sys_tenant(id bigint primary key)");
            jdbc.execute("insert into sys_tenant values(998405),(998406)");
            jdbc.execute("create table business_order(id bigint primary key,tenant_id bigint)");
            jdbc.execute("insert into business_order values(1,998405)");
            jdbc.execute("""
                    create table metadata_resource_head(id bigint primary key,
                        tenant_id bigint, owner_tenant_id bigint, operation_tenant_id bigint, entry_tenant_id bigint,
                        file_tenant_id bigint, storage_tenant_id bigint, parent_tenant_id bigint, dependency_tenant_id bigint,
                        agent_release_tenant_id bigint, release_tenant_id bigint, skill_release_tenant_id bigint,
                        capability_tenant_id bigint)
                    """);
            jdbc.execute("insert into metadata_resource_head(id) values(1)");
            guard.requireDeletable(998405L);
            for (String column : List.of("tenant_id", "owner_tenant_id", "operation_tenant_id", "entry_tenant_id",
                    "file_tenant_id", "storage_tenant_id", "parent_tenant_id", "dependency_tenant_id",
                    "agent_release_tenant_id", "release_tenant_id", "skill_release_tenant_id", "capability_tenant_id")) {
                jdbc.update("update metadata_resource_head set " + column + "=998405 where id=1");
                assertThatThrownBy(() -> guard.requireDeletable(998405L))
                        .isInstanceOf(IamTenantManagementException.class);
                guard.requireDeletable(998406L);
                jdbc.update("update metadata_resource_head set " + column + "=null where id=1");
            }
            for (String table : List.of("file_storage_write_obligation", "managed_function_invocation", "sandbox_execution", "file_parse_flow_run", "file_parse_flow_node", "file_parse_flow_attempt", "file_parse_flow_decision", "file_parse_flow_item", "file_parse_flow_dependency", "file_parse_preprocess_unit", "file_parse_preprocess_unit_output", "file_parse_resource_lease",
                    "file_parse_debug_case", "file_parse_debug_case_action", "file_parse_debug_case_revision", "file_parse_debug_run", "file_parse_debug_run_case",
                    "file_parse_debug_run_source", "file_parse_debug_source_pin", "file_parse_debug_staging", "file_parse_debug_technical_file", "file_parse_debug_ocr_call", "file_parse_failed_diagnostic_evidence")) {
                jdbc.execute("create table " + table + "(id bigint primary key,tenant_id bigint not null,source_app_id bigint not null)");
                jdbc.execute("insert into " + table + " values(1,998405,2)");
                assertThatThrownBy(() -> guard.requireDeletable(998405L)).isInstanceOf(IamTenantManagementException.class);
                guard.requireDeletable(998406L);
                jdbc.execute("delete from " + table);
            }
            status.setRollbackOnly();
        });
    }

    @Test
    void durableStorageWriteBlocksTenantDeletionWithoutAnyBusinessFileRow() throws Exception {
        long tenantId = 998410L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, tenantId);
        var lifecycle = new io.saasforge.file.application.StorageWriteLifecycle(
                new io.saasforge.file.adapter.persistence.jdbc.JdbcStorageWriteRepository(jdbc), transactions,
                ignored -> { throw new AssertionError("no cleanup is authorized by this fixture"); });
        var platform = io.saasforge.file.domain.StorageWriteObligation.Execution.platform(1L, "storage-test-registration");
        lifecycle.registerTarget(new io.saasforge.file.domain.StorageWriteObligation.Target(998410L, "MINIO", "owned-test",
                "https://storage-deletion.test", "sdk-region", "read-region"), platform);
        var identity = new io.saasforge.file.domain.StorageWriteObligation.Identity(998410L, tenantId, 2L, 998410L, 998410L,
                998410L, "test/998410", "TEST998410", "TEST", "resource", "OUTPUT", "application/pdf", 1L, "a".repeat(64),
                io.saasforge.file.domain.StorageWriteObligation.Mode.DIRECT, null, null);
        lifecycle.reserve(identity, io.saasforge.file.domain.StorageWriteObligation.Execution.system(tenantId, 2L, "job:original-write"));
        rejectDeletion(tenantId);
        assertThat(count("file_storage_write_obligation", tenantId)).isEqualTo(1);
    }

    private void rejectDeletion(long tenantId) {
        assertThatThrownBy(() -> service.deleteTenant(admin(), new DeleteManagedTenantCommand(tenantId)))
                .isInstanceOf(IamTenantManagementException.class)
                .extracting(error -> ((IamTenantManagementException) error).errorCode())
                .isEqualTo("IAM_TENANT_IN_USE");
        assertThat(jdbc.queryForObject("select count(*) from sys_tenant where id=?", Integer.class, tenantId)).isEqualTo(1);
    }

    private void seedInitialization(long tenantId) throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, tenantId);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(?,?,1,'ACTIVE',now(),now(),now())", tenantId, tenantId);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,?,'ACTIVE',now(),now())", tenantId, tenantId);
        jdbc.update("""
                insert into sys_org_unit(id,tenant_id,org_code,org_name,org_type,path,level,status,created_at,updated_at)
                values (?,?,'ROOT','Root','PLATFORM','/',0,'ACTIVE',now(),now())
                """, tenantId, tenantId);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values (?,?,'SUPER_ADMIN','Administrator','INTERNAL','ACTIVE',now(),now())
                """, tenantId, tenantId);
    }

    private void insertJob(long tenantId) {
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,requested_by_type,job_type,
                    biz_type,biz_id,trigger_mode,status,max_attempts,attempts,progress_percent,next_run_at,
                    finished_at,created_at,updated_at)
                values (?,?,1,'APP','SYSTEM','tenant-deletion-test','test',?,'MANUAL','SUCCEEDED',1,1,100,
                    now(),now(),now(),now())
                """, tenantId, tenantId, Long.toString(tenantId));
    }

    private int count(String table, long tenantId) {
        return jdbc.queryForObject("select count(*) from " + table + " where tenant_id=?", Integer.class, tenantId);
    }

    private static SecurityContext admin() {
        return new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 1L, "Administrator", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), "tenant-deletion-test");
    }
}
