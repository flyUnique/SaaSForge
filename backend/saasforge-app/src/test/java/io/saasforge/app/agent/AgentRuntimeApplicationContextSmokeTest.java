package io.saasforge.app.agent;

import io.saasforge.agent.application.security.AgentManagementAccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler;
import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHook;
import io.saasforge.agent.application.approval.AgentApprovalExpiryReconciler;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciler;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.application.runtime.AgentRunWakeupReconciler;
import io.saasforge.agent.application.runtime.DefaultAgentRuntimeGovernanceService;
import io.saasforge.agent.application.runtime.DefaultCapabilityGateway;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.agent.schedule.AgentRunScheduledTaskHandler;
import io.saasforge.app.agent.schedule.AgentScheduleAsyncJobHandler;
import io.saasforge.app.agent.schedule.AgentScheduleService;
import io.saasforge.app.agent.security.SysUserBearerAgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.studio.AgentStudioController;
import io.saasforge.app.agent.studio.AgentStudioResourceCatalogService;
import io.saasforge.app.agent.web.AgentApprovalController;
import io.saasforge.app.agent.web.AgentPolicyController;
import io.saasforge.app.agent.web.AgentRunController;
import io.saasforge.app.agent.web.AgentThreadController;
import io.saasforge.app.agent.web.AgentUsageController;
import io.saasforge.app.agent.workflow.AgentWorkflowNodeExecutorResolver;
import io.saasforge.app.agent.workflow.AgentWorkflowRunSignalHook;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.scheduledtask.core.service.ScheduledTaskHandlerRegistry;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "saasforge.redis.enabled=false",
            "saasforge.messaging.enabled=false",
            "saasforge.ocr.enabled=false",
            "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=false",
            "saasforge.agent.platform-hard-policy.execution-enabled=true",
        })
@Import(AgentRuntimeApplicationContextSmokeTest.AgentRuntimeSmokeConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@org.springframework.test.annotation.DirtiesContext(
        classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class AgentRuntimeApplicationContextSmokeTest {
    // JUnit lifecycle methods run before Testcontainers' afterAll callback stops the class
    // database.
    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(
            @Autowired org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        new org.springframework.test.context.TestContextManager(
                        AgentRuntimeApplicationContextSmokeTest.class)
                .getTestContext()
                .markApplicationContextDirty(
                        org.springframework.test.annotation.DirtiesContext.HierarchyMode
                                .EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private ApplicationContext context;

    @Test
    void registersPublicationForEnabledAgentMetadata() {
        assertThat(context.getBeansOfType(
                io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider.class).values())
                .extracting(io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider::resourceType)
                .contains("AGENT_RELEASE", "AGENT_SKILL_RELEASE", "AGENT_CAPABILITY", "AGENT_POLICY");
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void registersRuntimeRunnerHandlerAndCrashGapContributorsOnSharedAsyncScheduler() {
        assertThat(context.getBeansOfType(
                io.saasforge.agent.application.AgentRunSubmissionService.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                io.saasforge.agent.application.thread.AgentThreadService.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                io.saasforge.agent.application.thread.AgentConversationQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                io.saasforge.app.agent.stream.AgentConversationStreamService.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                io.saasforge.app.agent.studio.AgentPreviewService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunResumeCoordinator.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunDeliveryReconciliationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentApprovalExpiryReconciler.class)).hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.port.context.AgentSessionSourcePolicy.class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.port.runtime.AgentOutputEventProjection.class))
                .hasSize(1);
        assertThat(context.getBeansOfType(AgentRunWakeupReconciler.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunDeliveryReconciler.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentExecutionPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunAsyncJobHook.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentWorkflowNodeExecutorResolver.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentWorkflowRunSignalHook.class)).hasSize(1);
        assertThat(context.getBeansOfType(SysUserBearerAgentCurrentSecurityContextResolver.class))
                .hasSize(1);
        assertThat(context.getBeansOfType(DefaultAgentRuntimeGovernanceService.class)).hasSize(1);
        assertThat(context.getBeansOfType(DefaultCapabilityGateway.class)).hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.runtime.AgentNativeToolService
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.mcp.AgentMcpDiscoveryService.class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.mcp.AgentMcpToolPublicationService
                                        .class))
                .hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator.class).values())
                .filteredOn(validator -> validator.executionTarget() == io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.MCP)
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.app.agent.mcp.StreamableHttpAgentMcpClient.class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.runtime.McpCapabilityExecutor
                                        .class))
                .hasSize(1);
        assertThat(context.containsBean("agentMcpResourceContextResolver")).isFalse();
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.approval.AgentApprovalPreviewService
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.app.agent.web.AgentApprovalPreviewController.class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.skill.AgentSkillContentQueryService
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.app.agent.web.AgentSkillContentController.class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard
                                        .class))
                .hasSize(1);
        assertThat(context.getBeansOfType(AgentThreadService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentDefinitionService.class)).hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory
                                        .class))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                io.saasforge.agent.adapter.agentscope.model
                                        .AgentScopeModelObservation.Factory.class))
                .hasSize(1);
        assertThat(context.getBeansOfType(AgentCapabilityCatalogQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentModelProfileCatalogQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.class))
                .hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.application.skill.AgentSkillService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentManagementAccess.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.application.directory.AgentDirectoryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.application.directory.AgentLifecycleService.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.application.directory.AgentDraftDeletionService.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.app.agent.web.AgentDraftDeletionController.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.agent.port.metadata.AgentMcpBindingHistory.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.app.agent.web.AgentLifecycleController.class)).hasSize(4);
        assertThat(context.getBeansOfType(io.saasforge.app.agent.web.AgentDirectoryController.class)).hasSize(5);
        assertThat(context.getBeansOfType(AgentRuntimeQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentApprovalQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentUsageQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentPolicyManagementService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentApprovalService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentDraftRepository.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentDraftService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentScheduleService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunScheduledTaskHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentScheduleAsyncJobHandler.class)).hasSize(1);
        assertThat(
                        context.getBean(ScheduledTaskHandlerRegistry.class)
                                .find(AgentRunScheduledTaskHandler.HANDLER_KEY))
                .containsInstanceOf(AgentRunScheduledTaskHandler.class);
        assertThat(context.getBeansOfType(AgentStudioController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentStudioResourceCatalogService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentThreadController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentRunController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentApprovalController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentPolicyController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AgentUsageController.class)).hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobHandler.class).values())
                .filteredOn(handler -> AgentRunJobConstants.JOB_TYPE.equals(handler.jobType()))
                .hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobHandler.class).values())
                .filteredOn(
                        handler ->
                                AgentRunScheduledTaskHandler.HANDLER_KEY.equals(handler.jobType()))
                .hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobHook.class).values())
                .filteredOn(AgentRunAsyncJobHook.class::isInstance)
                .hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobHook.class).values())
                .filteredOn(AgentWorkflowRunSignalHook.class::isInstance)
                .hasSize(1);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AgentRuntimeSmokeConfiguration {
        @Bean
        io.saasforge.ai.port.AiModelProfileRegistry nativeProfiles() {
            return mock(io.saasforge.ai.port.AiModelProfileRegistry.class);
        }

        @Bean
        io.saasforge.ai.application.AiInvocationLifecycleService nativeLifecycle() {
            return mock(io.saasforge.ai.application.AiInvocationLifecycleService.class);
        }

        @Bean
        GovernedModelTurnService governedModelTurnService() {
            return mock(GovernedModelTurnService.class);
        }
    }
}
