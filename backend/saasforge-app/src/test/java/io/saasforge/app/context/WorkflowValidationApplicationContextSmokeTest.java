package io.saasforge.app.context;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.workflow.application.WorkflowGraphExecuteReadyAsyncJobHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"})
@Import(BiApplicationContextSmokeTest.StorageTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class WorkflowValidationApplicationContextSmokeTest {
    @Test
    void workflowTransitionValidationUsesTheNativeRepository() {
        var validator = context.getBean(io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator.class);
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(validator, "templates"))
                .isSameAs(context.getBean(io.saasforge.workflow.port.WorkflowTemplateRepository.class));
    }

    @Test
    void notificationAndManagedFunctionAsyncChainsReachTheApplicationContext() {
        assertThat(context.getBean(io.saasforge.notification.application.MessageRuleValidator.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.notification.application.NotificationApplicationService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.notification.adapter.messaging.NotificationSendJobHandler.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.notification.adapter.messaging.NotificationEventListener.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.notification.adapter.messaging.NotificationActionTriggerListener.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.managedfunction.application.ManagedFunctionService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.managedfunction.application.ManagedFunctionService.AsyncInvocationSupport.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport.class)).isNotNull();
    }

    @Test
    void allDeclaredNativeMetadataProvidersReachTheApplicationReader() {
        var metadataRegistry = context.getBean(io.saasforge.metadatachange.core.MetadataResourceRegistry.class);
        assertThat(context.getBean(io.saasforge.metadatachange.port.MetadataRevisionReader.class)).isNotNull();
        for (String type : List.of("REPORT", "BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART", "BI_DASHBOARD",
                "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY", "EXCHANGE_TEMPLATE", "AI_PROMPT", "MESSAGE_TEMPLATE", "WORKFLOW_TEMPLATE",
                "FILE_PARSE_PROFILE", "CONTRACT_TEMPLATE", "AGENT_RELEASE", "AGENT_SKILL_RELEASE", "AGENT_CAPABILITY",
                "SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE", "IAM_INITIALIZATION_TEMPLATE")) {
            assertThat(metadataRegistry.nativeProvider(type)).as("application native source %s", type).isPresent();
        }
    }

    @Test
    void pendingControlTokensWakeOnlyTheirInstanceAndAreConsumedOnceInPostgres() {
        var instances = context.getBean(io.saasforge.workflow.port.WorkflowInstanceRepository.class);
        var runs = context.getBean(io.saasforge.workflow.port.graph.WorkflowGraphRunRepository.class);
        var engine = context.getBean(io.saasforge.workflow.core.runtime.GraphWorkflowEngine.class);
        var tokenMapper = context.getBean(io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowTokenMapper.class);
        var due = java.time.Instant.parse("2026-09-08T00:00:00Z");
        for (long app : List.of(22L, 23L)) {
            context.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update("""
                    insert into sys_app(id, app_code, app_name, app_type, status, created_at, updated_at)
                    values (?, ?, ?, 'BUSINESS', 'ACTIVE', now(), now())
                    """, app, "workflow-smoke-" + app, "Workflow smoke " + app);
            long runId = 980000L + app;
            long tokenId = 990000L + app;
            instances.save(new io.saasforge.workflow.core.WorkflowInstance(31L, app, runId, "pending-smoke-" + app, WorkflowFlowMode.GRAPH, 1, io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE, due, null, null, due, due, 0, 1L, "sha256:" + "a".repeat(64)));
            runs.insertToken(new io.saasforge.workflow.core.runtime.WorkflowToken(tokenId, 31L, runId,
                    "pending", null, "start", "success", "end", null, null, 0, "root", "PENDING", Map.of(), due, null));
            assertThat(engine.nextExecutionAt(app, 31L, runId)).contains(due);
            assertThat(runs.findNextWakeupAt(32L, runId)).isEmpty();
            assertThat(tokenMapper.finishPending(32L, runId, tokenId, "CONSUMED", due)).isZero();
            assertThat(tokenMapper.finishPending(31L, runId + 100, tokenId, "CONSUMED", due)).isZero();
            assertThat(tokenMapper.finishPending(31L, runId, tokenId, "CONSUMED", due)).isEqualTo(1);
            assertThat(tokenMapper.finishPending(31L, runId, tokenId, "CONSUMED", due)).isZero();
            assertThat(engine.nextExecutionAt(app, 31L, runId)).isEmpty();
        }
        assertThatThrownBy(() -> engine.nextExecutionAt(23L, 31L, 980022L)).isInstanceOf(IllegalArgumentException.class);
    }
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private ApplicationContext context;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void realApplicationDiscoversValidationAndReportsMissingSchemaWithoutInstallingFakeContracts() {
        assertThat(context.getBeansOfType(WorkflowGraphExecuteReadyAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ScheduledTaskHandler.class).values())
                .noneMatch(handler -> handler.getClass().getName().contains("app.workflow"));
        assertThat(context.getBeansOfType(WorkflowGraphReleaseCompiler.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.workflow.core.runtime.WorkflowWaitNodeExecutorResolver.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkflowTemplateCompilationGuard.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkflowTemplateLifecycleTransactionGuard.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkflowTemplateReleaseFinalizer.class)).hasSize(1);
        assertThat(org.springframework.aop.support.AopUtils.isAopProxy(context.getBean(WorkflowTemplateReleaseFinalizer.class))).isTrue();
        var useCase = context.getBean(WorkflowTemplateManagementUseCase.class);
        var security = new SecurityContext(new TenantContext(31L, "tenant", "BUSINESS", "Tenant", 1),
                new AppContext(22L, "app", "App", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 77L, "Tester", "INTERNAL"),
                Set.of(), Set.of(), List.of(), null);
        var rule = Map.<String, Object>of("ruleKey", "r", "portKey", "yes", "priority", 1, "authoringMode", "EXPRESSION",
                "expression", Map.of("providerCode", "OTHER", "providerContractVersion", "2", "dialectVersion", "D", "source", "input.ok == true"));
        var nativeCondition = Map.<String, Object>of("condition", Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "rules", List.of(rule)));
        var snapshot = snapshot(nativeCondition);
        var result = useCase.validateDraft(security, snapshot);
        assertThat(result.errors()).extracting(WorkflowTemplateValidationResult.Error::code).contains("WORKFLOW_DATA_SCHEMA_UNAVAILABLE");
        assertThat(result.errors().getFirst().nodeKey()).isEqualTo("gate");
        assertThat(snapshot.id()).isNull();
        assertThat(snapshot.version()).isEqualTo(7);
        assertThat(snapshot.compiledPayload()).isEmpty();
        assertThat(useCase.validateDraft(security, snapshot(Map.of("conditionKey", "legacy"))).valid()).isFalse();
    }

    private static WorkflowTemplate snapshot(Map<String, Object> condition) {
        var nodes = List.of(node("start", WorkflowNodeType.START, 0, Map.of()), node("gate", WorkflowNodeType.CONDITION, 10, condition),
                node("end", WorkflowNodeType.END, 20, Map.of()));
        var graph = new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("a", "start", "done", "gate", Map.of()),
                new WorkflowGraphEdge("b", "gate", "yes", "end", Map.of())), Map.of(), Map.of("canvas", "unchanged"));
        return new WorkflowTemplate(null, 22L, 31L, "actual-flow", "Flow", WorkflowFlowMode.GRAPH, 7, WorkflowTemplateStatus.DRAFT,
                "scope", nodes, Map.of("nested", Map.of("kept", true)), graph, Map.of(), null, "Description", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowValidationApplicationContextSmokeTest"), java.time.Instant.EPOCH));
    }

    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type, int order, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", order, true, Map.of(), Map.of(), config, Map.of());
    }
}
