package io.saasforge.app.metadatarelease;

import io.saasforge.app.workflow.application.WorkflowManualStartService;
import io.saasforge.app.workflow.application.WorkflowManualStartService.WorkflowStartPreview;
import io.saasforge.app.workflow.application.WorkflowManualStartService.WorkflowStartRequest;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowManualStartPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired private WorkflowTemplateManagementUseCase templates;
    @Autowired private WorkflowManualStartService manual;

    @Test
    void oneReceiptForConcurrentRequestsAndNoCrossAppOrTenantReplay() throws Exception {
        var user = context(1L);
        var otherApp = context(2L);
        var otherTenant = anotherTenant();
        String flow = "manual-request-scope";
        publish(user, flow, MetadataScope.APP);
        publish(otherApp, flow, MetadataScope.APP);
        var first = manual.preview(user, flow);
        var key = UUID.randomUUID().toString();
        var command = request(first, key);
        var begin = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var calls = List.of(1, 2).stream().map(ignored -> pool.submit(() -> {
                begin.await();
                return manual.submit(user, command).runId();
            })).toList();
            begin.countDown();
            var run = calls.getFirst().get(30, TimeUnit.SECONDS);
            assertThat(calls.getLast().get(30, TimeUnit.SECONDS)).isEqualTo(run);
            assertThat(manual.receipt(user, key).runId()).isEqualTo(run);
        }
        assertThat(jdbc.queryForObject("select count(*) from workflow_instance where flow_code=?", Integer.class, flow))
                .isOne();
        for (var other : List.of(otherTenant, otherApp)) {
            assertCode("WORKFLOW_START_NOT_FOUND", () -> manual.receipt(other, key));
            assertCode("WORKFLOW_TEMPLATE_BINDING_INVALID", () -> manual.submit(other, command));
            var local = manual.preview(other, flow);
            assertThat(local.confirmationDigest()).isNotEqualTo(first.confirmationDigest());
            assertThat(manual.submit(other, request(local, key)).runId()).isNotEqualTo(manual.receipt(user, key).runId());
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from workflow_run_execution_authority
                where manual_start_request_id=? and principal_type='SYS_USER' and principal_id=1
                """, Integer.class, key)).isEqualTo(3);
        assertCode("WORKFLOW_START_REQUEST_CONFLICT", () -> manual.submit(user,
                new WorkflowStartRequest(key, flow, first.version(), first.confirmationDigest(), Map.of("other", 1))));
    }

    @Test
    void sameVersionTenantOverrideMakesAppPreviewStaleAndRevokedSessionCannotReplay() {
        var user = context(1L);
        String flow = "manual-release-conflict";
        publish(user, flow, MetadataScope.APP);
        var before = manual.preview(user, flow);
        var original = request(before, UUID.randomUUID().toString());
        var started = manual.submit(user, original);
        publish(user, flow, MetadataScope.TENANT);
        var after = manual.preview(user, flow);
        assertThat(after.version()).isEqualTo(before.version());
        assertThat(after.metadataScope()).isEqualTo("TENANT");
        assertCode("WORKFLOW_TEMPLATE_BINDING_INVALID", () -> manual.submit(user,
                request(before, UUID.randomUUID().toString())));
        assertCode("WORKFLOW_TEMPLATE_BINDING_INVALID", () -> manual.submit(user,
                new WorkflowStartRequest(UUID.randomUUID().toString(), flow, after.version() + 1, after.confirmationDigest(), Map.of())));
        assertCode("WORKFLOW_START_INPUT_INVALID", () -> manual.submit(user,
                new WorkflowStartRequest(UUID.randomUUID().toString(), flow, after.version(), after.confirmationDigest(), Map.of("extra", true))));
        assertThat(manual.submit(user, original).runId()).isEqualTo(started.runId());
        assertThat(sessions.revokeByPrincipal(1L, PrincipalType.SYS_USER, 1L, RefreshClientType.ADMIN_WEB,
                "formal-native-fixture-1", "workflow-manual-test")).isPositive();
        assertThatThrownBy(() -> manual.submit(user, original)).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> manual.receipt(user, original.requestId())).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> manual.preview(user, flow)).isInstanceOf(ApplicationException.class);
        assertThat(jdbc.queryForObject("select count(*) from workflow_instance where flow_code=?", Integer.class, flow))
                .isOne();
    }

    @Test
    void startOnlyCallerCanReadOnlyTheirOwnReceiptAndLosesAccessAsSoonAsTheAllScopeIsRevoked() {
        var publisher = context(1L);
        String flow = "manual-start-only";
        publish(publisher, flow, MetadataScope.TENANT);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(97121,1,'WORKFLOW_START_ONLY','Workflow starter','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(97122,90002,1,'ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(97123,1,90002,97121,now())");
        jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 97124,1,97121,id,now() from sys_permission
                where permission_code='workflow:run:start' and metadata_scope='GLOBAL'
                """);
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(97125,1,'workflow:run','ALL',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select 97126,1,97121,id,now() from sys_data_scope
                where tenant_id=1 and resource_code='workflow:run' and scope_type='ALL'
                """);
        var auth = authentication.createSecurityContext(90002L, 1L, registeredApplications.requireAppContext(1L));
        var created = sessions.create(new CreateRefreshSessionCommand(auth, RefreshClientType.ADMIN_WEB,
                "formal-native-fixture-1", SessionAuthenticationOrigin.nativeAuthentication()));
        var caller = auth.withSessionId(created.sessionId());
        assertThat(caller.hasPermission("workflow:run:read")).isFalse();
        assertThat(caller.hasPermission("workflow:run:runtime-read")).isFalse();
        assertThat(caller.hasPermission("workflow:template:edit")).isFalse();
        var preview = manual.preview(caller, flow);
        var accepted = request(preview, UUID.randomUUID().toString());
        var receipt = manual.submit(caller, accepted);
        assertThat(manual.receipt(caller, accepted.requestId()).runId()).isEqualTo(receipt.runId());
        assertCode("WORKFLOW_START_NOT_FOUND", () -> manual.receipt(publisher, accepted.requestId()));
        jdbc.update("delete from sys_role_data_scope where id=97126 and tenant_id=1 and role_id=97121");
        assertCode("WORKFLOW_START_FORBIDDEN", () -> manual.submit(caller, accepted));
        assertCode("WORKFLOW_START_FORBIDDEN", () -> manual.submit(caller, request(preview, UUID.randomUUID().toString())));
        assertCode("WORKFLOW_START_FORBIDDEN", () -> manual.receipt(caller, accepted.requestId()));
        assertCode("WORKFLOW_START_FORBIDDEN", () -> manual.preview(caller, flow));
        assertThat(jdbc.queryForObject("select count(*) from workflow_instance where flow_code=?", Integer.class, flow))
                .isOne();
    }

    @Test
    void requiredNullableStartParameterRemainsAnExplicitNullInTheRun() {
        var caller = context(1L);
        String flow = "manual-null-input";
        publish(caller, flow, MetadataScope.TENANT, List.of(
                Map.of("path", "accepted", "type", "BOOLEAN", "required", true, "nullable", true)));
        var preview = manual.preview(caller, flow);
        assertThat(preview.fields()).singleElement().satisfies(field -> {
            assertThat(field.path()).isEqualTo("accepted");
            assertThat(field.required()).isTrue();
            assertThat(field.nullable()).isTrue();
        });
        var key = UUID.randomUUID().toString();
        assertCode("WORKFLOW_START_INPUT_INVALID", () -> manual.submit(caller, request(preview, key)));
        var run = manual.submit(caller, new WorkflowStartRequest(key, flow, preview.version(), preview.confirmationDigest(),
                Collections.singletonMap("accepted", null)));
        assertThat(jdbc.queryForObject("""
                select input_refs_payload = '{"accepted":null}'::jsonb
                from workflow_node_run where tenant_id=? and workflow_instance_id=? and node_type='START'
                """, Boolean.class, caller.tenantId(), run.runId())).isTrue();
    }

    private SecurityContext anotherTenant() {
        jdbc.update("""
                insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                values(97101,'manual-tenant','Manual fixture','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())
                """);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)
                values(97102,97101,1,'ACTIVE','{}'::jsonb,now(),now(),now(),0)
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(97103,1,97101,'ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(97104,97101,'SUPER_ADMIN','Manual fixture','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(97105,97101,1,97104,now())");
        return newSession(1L, 97101L);
    }

    private void publish(SecurityContext user, String code, MetadataScope scope) {
        publish(user, code, scope, List.of());
    }

    private void publish(SecurityContext user, String code, MetadataScope scope, List<Map<String, Object>> fields) {
        var start = new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM,
                "start", 1, true, Map.of(), Map.of(), Map.of("startInput", Map.of("schemaVersion", 1,
                "mode", fields.isEmpty() ? "EMPTY" : "DECLARED", "fields", fields)), Map.of());
        var end = new WorkflowNodeTemplate("end", "End", WorkflowNodeType.END, WorkflowOwnerType.PLATFORM,
                "end", 2, true, Map.of(), Map.of(), Map.of(), Map.of());
        var graph = new WorkflowGraphDefinition(List.of(
                new WorkflowGraphEdge("start-end", "start", "success", "end", Map.of())), Map.of(), Map.of());
        var draft = templates.createDraft(new CreateWorkflowTemplateDraftCommand(user, scope, code,
                "Manual acceptance", WorkflowFlowMode.GRAPH, List.of(start, end), graph));
        var prepared = templates.preparePublish(user, code, draft.version(), scope);
        templates.publish(user, code, draft.version(), scope, prepared.authoringDigest(), prepared.revisionDigest());
    }

    private static WorkflowStartRequest request(WorkflowStartPreview preview, String requestId) {
        return new WorkflowStartRequest(requestId, preview.flowCode(), preview.version(), preview.confirmationDigest(), Map.of());
    }

    private static void assertCode(String code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApplicationException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
