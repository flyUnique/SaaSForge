package io.saasforge.app.db;

import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugAuthorization;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class CurrentPlatformSchemaPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;
    private Flyway flyway;

    @BeforeEach
    void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name='file_parse_execution_unit' and column_name in ('failure_kind','failure_evidence','failure_digest')", String.class))
                .containsExactlyInAnyOrder("failure_kind", "failure_evidence", "failure_digest");
        PlatformSchemaFixture.seedScope(source, 2L, 9L);
    }

    @Test
    void initializesTheWholePlatformAndRevalidatesWithoutRepeatingChanges() {
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='public' and table_type='BASE TABLE' and table_name<>'flyway_schema_history'", Integer.class))
                .isEqualTo(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT);
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema='public' and column_name in ('app_id','source_app_id') and column_default is not null", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.columns
                where table_schema='public' and column_default is not null
                and (column_name like '%by_type' or column_name like '%by_id'
                    or column_name in ('created_by','updated_by','actor_type','actor_id'))
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select status from sys_user where username='admin'", String.class)).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class)).isEqualTo("!INITIALIZATION_REQUIRED");
        assertThat(jdbc.queryForObject("select app_code from sys_app where id=1", String.class)).isEqualTo("platform");
        assertThat(jdbc.queryForObject("select client_code from sys_app_client where app_id=1", String.class))
                .isEqualTo("platform-admin-web");
        assertThat(jdbc.queryForObject("select count(*) from sys_permission where permission_code in ('file-parsing:debug-case:manage','file-parsing:debug-run:execute','file-parsing:debug-result:read') and metadata_scope='GLOBAL' and app_id is null and api_key_enabled=false and created_by_type='SYSTEM' and created_by_id is null",Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from sys_role_permission rp join sys_permission p on p.id=rp.permission_id where p.permission_code in ('file-parsing:debug-case:manage','file-parsing:debug-run:execute','file-parsing:debug-result:read')",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from message_template", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_use_case", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ai_prompt_template", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid='agent_mcp_connection'::regclass
                and conname='ck_agent_mcp_connection_transport'
                """, String.class)).contains("STREAMABLE_HTTP").doesNotContain("HTTP_SSE");
    }

    @Test
    void currentMetadataMaintenanceAndPrimaryInputHaveNoHistoricalFallbackStorage() {
        assertThat(jdbc.queryForObject("select to_regclass('public.sys_user_binding')::text", String.class)).isNull();
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.columns where table_schema='public'
                    and table_name in ('sys_permission','document_template','document_template_mapping','workflow_template')
                    and column_name in ('created_actor_provenance','updated_actor_provenance')
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                select pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace
                where n.nspname='public' and p.proname in ('document_template_publication_head_validate',
                    'enforce_document_configuration_audit','enforce_workflow_template_audit','permission_maintenance_actor_guard')
                """, String.class)).hasSize(4).allSatisfy(body -> assertThat(body).doesNotContain("actor_provenance", "UNKNOWN_HISTORY"));
        assertThat(jdbc.queryForObject("""
                select is_nullable from information_schema.columns where table_schema='public'
                    and table_name='file_parse_request' and column_name='input_file_code'
                """, String.class)).isEqualTo("NO");
        assertThat(jdbc.queryForObject("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid='file_parse_request'::regclass and conname='file_parse_request_primary_input_code_check'
                """, String.class)).contains("input_file_code", "btrim");
    }

    @Test
    void primaryInputMustBeExplicitAndNonblankAtPersistence() {
        String insert = """
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,
                    business_handler_code,input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,
                    status,requested_by_type,requested_by_id,created_at,version_no)
                values(777001,1,1,777011,777012,'fixture_profile','fixture_handler',?,repeat('a',64),'fixture','777001',
                    777021,'explicit-primary-input','CREATED','SYS_USER',71,now(),0)
                """;
        assertThatThrownBy(() -> jdbc.update(insert, (String) null)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("input_file_code");
        for (String missing : java.util.List.of("", " ")) {
            assertThatThrownBy(() -> jdbc.update(insert, missing)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("file_parse_request_primary_input_code_check");
        }
        jdbc.update(insert, "fixture-primary-input");
        assertThat(jdbc.queryForObject("select input_file_code from file_parse_request where id=777001", String.class))
                .isEqualTo("fixture-primary-input");
    }

    @Test
    void metadataReleaseSnapshotVersionsMustBeExplicit() {
        assertThat(jdbc.queryForList("""
                select column_default from information_schema.columns
                where table_schema='public'
                    and table_name in ('metadata_release_application', 'metadata_release_application_item',
                        'metadata_release_application_preview', 'metadata_release_resource_mapping')
                    and column_name in ('schema_version', 'reference_schema_version')
                order by table_name
                """, String.class)).hasSize(4).containsOnlyNulls();
    }

    @Test
    void initializationDoesNotGrantExampleRolesOrPretendOptionalSandboxResourcesAreConfigured() {
        assertThat(jdbc.queryForList("select role_code from sys_role", String.class)).containsExactly("SUPER_ADMIN");
        assertThat(jdbc.queryForObject("select count(*) from sys_role_permission", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sys_data_scope", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_template", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_profile", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_capability", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_capability_version", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from agent_metadata_publication_selection", Integer.class)).isZero();
    }

    @Test
    void registersEveryCurrentApiPermissionInItsExplicitMetadataScope() throws Exception {
        var resources = new PathMatchingResourcePatternResolver();
        var readers = new CachingMetadataReaderFactory(resources);
        var required = new TreeSet<String>();
        String annotation = RequirePermission.class.getName();
        String mainClasses = SaaSForgeApplication.class.getProtectionDomain().getCodeSource().getLocation().toString();
        for (var resource : resources.getResources(mainClasses + "io/saasforge/app/**/*.class")) {
            var metadata = readers.getMetadataReader(resource).getAnnotationMetadata();
            var classPermission = metadata.getAnnotationAttributes(annotation);
            if (classPermission != null) {
                required.add((String) classPermission.get("permissionCode"));
            }
            for (var method : metadata.getAnnotatedMethods(annotation)) {
                required.add((String) method.getAnnotationAttributes(annotation).get("permissionCode"));
            }
        }
        assertThat(required).hasSizeGreaterThan(100);
        var appScoped = Set.of(ToolDebugAuthorization.EXECUTE, ToolDebugAuthorization.READ);
        assertThat(required).containsAll(appScoped);
        var globalRequired = new TreeSet<>(required);
        globalRequired.removeAll(appScoped);
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and status='ACTIVE'
                """, String.class)).containsAll(globalRequired);
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission where permission_code in (?,?)
                    and permission_type='API' and metadata_scope='APP' and tenant_id is null
                    and app_id=(select app_id from sys_app_client where client_code='platform-admin-web')
                    and status='ACTIVE' and api_key_enabled=false and api_key_risk_level='FORBIDDEN'
                """, String.class, ToolDebugAuthorization.EXECUTE, ToolDebugAuthorization.READ))
                .containsExactlyInAnyOrderElementsOf(appScoped);
        assertThat(jdbc.queryForObject("select count(*) from sys_permission where permission_code in (?,?)",
                Integer.class, ToolDebugAuthorization.EXECUTE, ToolDebugAuthorization.READ)).isEqualTo(2);
    }

    @Test
    void registersIndependentSharedCredentialActionsWithoutImplicitGrantsOrApiKeys() {
        var expected = new TreeSet<String>();
        for (String scope : Set.of("app", "platform")) {
            for (String action : Set.of("read", "write", "rotate", "disable", "revoke")) {
                expected.add("credential:" + scope + "-record:" + action);
            }
            expected.add("credential:" + scope + "-binding:write");
            expected.add("credential:" + scope + "-material:use");
        }
        assertThat(jdbc.queryForList("""
                select p.permission_code from sys_permission p
                where p.resource_code ~ '^credential:(app|platform)-(record|binding|material)$'
                    and p.permission_type='API' and p.metadata_scope='GLOBAL' and p.status='ACTIVE'
                    and p.app_id is null and p.tenant_id is null
                    and p.api_key_enabled=false and p.api_key_risk_level='FORBIDDEN'
                    and p.created_by_type='SYSTEM' and p.created_by_id is null
                    and p.created_execution_reference='migration:V20261117102501'
                    and not exists (select 1 from sys_role_permission rp where rp.permission_id=p.id)
                """, String.class)).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void registersTodoActionsWithoutApiKeyOrImplicitRoleGrantsAndUsesCurrentMenuRoutes() {
        assertThat(jdbc.queryForList("""
                select permission_code from sys_permission
                where resource_code='todo:item' and metadata_scope='GLOBAL'
                and app_id is null and tenant_id is null and status='ACTIVE'
                and api_key_enabled=false and api_key_risk_level='FORBIDDEN'
                """, String.class)).containsExactlyInAnyOrder("todo:item:read", "todo:item:done", "todo:item:cancel");
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_role_permission rp join sys_permission p on p.id=rp.permission_id
                where p.resource_code='todo:item'
                """, Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_menu m join sys_app_client c on c.app_id=m.app_id
                where m.menu_code='platform.todos' and m.tenant_id is null
                and m.route_path='/platform/todos' and m.component_path='TodosPage'
                and m.permission_code='todo:item:read' and c.client_code='platform-admin-web'
                """, Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from sys_menu m join sys_app_client c on c.app_id=m.app_id
                where m.menu_code='platform.data-retention' and m.tenant_id is null
                and m.route_path='/platform/data-retention' and m.component_path='DataRetentionPage'
                and m.permission_code='maintenance:data-retention:read' and c.client_code='platform-admin-web'
                """, Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                select route_path from sys_menu where menu_type='MENU' and menu_code like 'bi.management.%'
                """, String.class)).containsExactlyInAnyOrder("/platform/bi/datasets", "/platform/bi/semantics",
                "/platform/bi/charts", "/platform/bi/dashboards");
    }

    @Test
    void removesFileAuthorizationWhilePreservingBusinessBindingsAndUploadBudgets() {
        assertThat(jdbc.queryForObject("select to_regclass('file_internal_artifact_upload_grant')::text", String.class)).isNull();
        assertThat(jdbc.queryForObject("select to_regclass('file_binding')::text", String.class)).isEqualTo("file_binding");
        assertThat(jdbc.queryForObject("select count(*) from sys_permission where permission_code like 'file:%'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint where conrelid='file_asset'::regclass and conname='file_asset_upload_maximum_bytes_check'", String.class))
                .contains("upload_maximum_bytes", "size_bytes");
    }

    @Test
    void rejectsAppRoutesWithMissingOrDifferentTemplateApp() {
        assertThatThrownBy(() -> sandboxRoute(81L, "APP", 1L, "APP", null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> sandboxRoute(82L, "APP", 1L, "APP", 2L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> sandboxRoute(83L, "GLOBAL", null, "APP", 1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        sandboxRoute(84L, "APP", 1L, "APP", 1L);
        sandboxRoute(85L, "APP", 2L, "GLOBAL", null);
        sandboxRoute(86L, "GLOBAL", null, "GLOBAL", null);
        assertThat(jdbc.queryForObject("select count(*) from sandbox_provider_route", Integer.class)).isEqualTo(3);
    }

    private void sandboxRoute(Long id, String scope, Long appId, String templateScope, Long templateAppId) {
        jdbc.update("""
                insert into sandbox_provider_route (
                    id, metadata_scope, app_id, code, route_version, provider_code, protocol_version, route_digest,
                    route_snapshot, enabled, published_at, created_at, updated_at, version_no,
                    created_by_type, created_by_id, updated_by_type, updated_by_id,
                    template_scope, template_app_id, template_code, template_version, template_digest
                ) values (?, ?, ?, ?, 1, 'sample', 'v1', 'sha256:' || repeat('a',64), '{}', true,
                    current_timestamp, current_timestamp, current_timestamp, 0, 'SYS_USER', 31, 'SYS_USER', 31,
                    ?, ?, 'sample', 1, 'sha256:' || repeat('b',64))
                """, id, scope, appId, "route-" + id, templateScope, templateAppId);
    }

    @Test
    void rejectsIncompleteConditionalIdentityAndStreamFactsInsteadOfAcceptingUnknownChecks() {
        assertThat(checkRow("im_event", "im_event_check", """
                {"kind":"STREAM_DELTA","body":{"delta":"plain text"},"body_expires_at":"2026-10-01T00:00:00Z",
                 "invocation_id":1}
                """)).isFalse();
        assertThat(checkRow("im_event", "im_event_check", """
                {"kind":"STREAM_DELTA","body":{"delta":"plain text"},"body_expires_at":"2026-10-01T00:00:00Z",
                 "invocation_id":1,"attempt_no":1,"sequence_no":1}
                """)).isTrue();
        assertThat(checkRow("im_external_binding", "im_external_binding_check1", """
                {"status":"ACTIVE","principal_id":31,"identity_reference":"session:9001"}
                """)).isFalse();
        assertThat(checkRow("im_external_binding", "im_external_binding_check1", """
                {"status":"ACTIVE","principal_id":31,"identity_reference":"session:9001",
                 "session_id":9001,"activated_by":31}
                """)).isTrue();
        assertThat(checkRow("im_dispatch", "im_dispatch_check1", """
                {"cancel_requested":true,"cancel_identity_reference":"session:9001"}
                """)).isFalse();
        assertThat(checkRow("im_dispatch", "im_dispatch_check1", """
                {"cancel_requested":true,"cancel_identity_reference":"session:9001",
                 "cancel_requested_by":31,"cancel_session_id":9001}
                """)).isTrue();
        for (String table : java.util.List.of("metadata_release_installation", "metadata_release_promotion")) {
            String constraint = table.endsWith("installation")
                    ? "ck_metadata_install_executor" : "ck_metadata_promotion_executor";
            assertThat(checkRow(table, constraint, "{\"executor_id\":31}")).isFalse();
            assertThat(checkRow(table, constraint, "{}")).isTrue();
            assertThat(checkRow(table, constraint, "{\"executor_type\":\"SYS_USER\",\"executor_id\":31}"))
                    .isTrue();
        }
    }

    private Boolean checkRow(String table, String constraint, String row) {
        String definition = jdbc.queryForObject("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid=?::regclass and conname=?
                """, String.class, table, constraint);
        return jdbc.queryForObject("select " + definition.substring("CHECK ".length())
                + " from jsonb_populate_record(null::" + table + ", ?::jsonb)", Boolean.class, row);
    }

    @Test
    void separatesAuditIdempotencyByAppAndPlatformAndRejectsMissingProvenance() {
        audit(1, "APP", 1L, 1L, "same-event", "SYS_USER", 31L, null);
        audit(2, "APP", 2L, 1L, "same-event", "SYS_USER", 31L, null);
        audit(3, "PLATFORM", null, 1L, "same-event", "SYSTEM", null, "bootstrap:test");
        assertThatThrownBy(() -> audit(4, "APP", 1L, 1L, "same-event", "SYS_USER", 31L, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(5, "APP", null, 1L, "missing-app", "SYS_USER", 31L, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(6, "PLATFORM", 1L, 1L, "wrong-app", "SYSTEM", null, "system:job"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(7, "APP", 1L, 1L, "missing-reference", "SYSTEM", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(8, "APP", 1L, 1L, "missing-actor", "SYS_USER", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(9, "APP", 1L, 1L, "sentinel-actor", "SYS_USER", 0L, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isEqualTo(3);
    }

    @Test
    void installsCrossTenantStudioConstraintsOnEveryOwnedChildTable() {
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_trigger t join pg_proc p on p.oid=t.tgfoid
                where p.proname='agent_validate_studio_scope' and not t.tgisinternal
                """, Integer.class)).isEqualTo(4);
    }

    @Test
    void bindsRuntimeScopeVersionStatusAndDurableEventsInTheInitializedDatabase() {
        assertThat(guardedTables("agent_validate_runtime_metadata_scope"))
                .containsExactlyInAnyOrder("agent_thread", "agent_run", "agent_tool_call", "agent_approval", "agent_usage_ledger");
        assertThat(guardedTables("im_record_change"))
                .containsExactlyInAnyOrder("im_conversation", "im_message", "im_dispatch", "im_delivery", "im_action");
        assertThat(guardedTables("bi_check_current_published_status"))
                .containsExactlyInAnyOrder("bi_dataset", "bi_dimension", "bi_metric", "bi_chart", "bi_dashboard");
        assertThat(guardedTables("bi_check_pointed_version_status"))
                .containsExactlyInAnyOrder("bi_dataset_version", "bi_dimension_version", "bi_metric_version", "bi_chart_version", "bi_dashboard_version");
        assertThat(guardedTables("prevent_published_report_version_mutation")).containsExactly("report_version");
        for (String table : java.util.List.of("im_event", "im_stream_attempt")) {
            assertThat(jdbc.queryForList("""
                    select confrelid::regclass::text from pg_constraint
                    where conrelid=?::regclass and contype='f'
                    """, String.class, table)).isEmpty();
        }
        assertThat(jdbc.queryForList("""
                select p.proname from pg_proc p join pg_namespace n on n.oid=p.pronamespace
                where n.nspname='public' and p.prorettype='trigger'::regtype
                and not exists(select 1 from pg_trigger t where t.tgfoid=p.oid)
                """, String.class)).isEmpty();
    }

    private java.util.List<String> guardedTables(String function) {
        return jdbc.queryForList("""
                select r.relname from pg_trigger t join pg_proc p on p.oid=t.tgfoid
                join pg_class r on r.oid=t.tgrelid
                where p.proname=? and not t.tgisinternal
                """, String.class, function);
    }

    private void audit(long id, String scope, Long app, Long tenant, String event, String actor, Long actorId, String reference) {
        jdbc.update("""
                insert into audit_log(id,execution_scope,source_app_id,tenant_id,event_id,event_type,schema_version,
                    actor_type,actor_id,execution_reference,action,resource_type,outcome,occurred_at,
                    payload_sensitivity,payload_persistence_policy,created_at)
                values(?,?,?,?,?,'test.event',1,?,?,?,'test.action','test-resource','SUCCESS',now(),'INTERNAL','NONE',now())
                """, id, scope, app, tenant, event, actor, actorId, reference);
    }
}
