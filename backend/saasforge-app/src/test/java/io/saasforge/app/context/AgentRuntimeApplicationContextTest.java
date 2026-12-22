package io.saasforge.app.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler;
import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHook;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.approval.AgentApprovalExpiryReconciler;
import io.saasforge.agent.application.approval.AgentApprovalExpiryService;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciler;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.application.runtime.AgentRunWakeupReconciler;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.autoconfigure.AgentApplicationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentAsyncJobAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentAsyncJobStatusAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentReconciliationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentRunControlAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentRuntimeAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentScopeAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentScopeToolAutoConfiguration;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.app.agent.config.AgentSecurityBridgeConfiguration;
import io.saasforge.app.agent.security.SysUserBearerAgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.telemetry.AgentTelemetryConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Clock;
import java.util.function.Supplier;

class AgentRuntimeApplicationContextTest {

    @Test
    void assemblesCompleteRuntimeOnlyWhenCriticalAppPortsAreAvailable() {
        applicationContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()

                                        .hasSingleBean(AgentTracePort.class)
                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .hasSingleBean(AgentRuntimeGovernancePort.class)
                                        .hasSingleBean(EffectiveAgentPolicyResolver.class)
                                        .hasSingleBean(AgentRuntimeBudgetGuard.class)
                                        .hasSingleBean(CapabilityGateway.class)
                                        .hasSingleBean(AgentRunResumeCoordinator.class)
                                        .hasSingleBean(AgentApprovalExpiryService.class)
                                        .hasSingleBean(AgentApprovalExpiryReconciler.class)
                                        .hasSingleBean(AgentRunWakeupReconciler.class)
                                        .hasSingleBean(AgentRunDeliveryReconciler.class)
                                        .hasSingleBean(AgentCurrentSecurityContextResolver.class)
                                        .hasSingleBean(
                                                SysUserBearerAgentCurrentSecurityContextResolver
                                                        .class)
                                        .hasSingleBean(AgentExecutionPort.class)
                                        .hasSingleBean(AgentRunAsyncJobHandler.class)
                                        .hasSingleBean(AgentRunAsyncJobHook.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        applicationContext(true, true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()

                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .hasSingleBean(AgentExecutionPort.class)
                                        .hasSingleBean(AgentRunAsyncJobHandler.class)
                                        .hasSingleBean(AgentRunAsyncJobHook.class));
    }

    @Test
    void missingSecurityResolverFailsClosedBeforeWorkerRegistration() {
        applicationContext( false, true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentCurrentSecurityContextResolver.class)
                                        .doesNotHaveBean(AgentExecutionPort.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHandler.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHook.class));
    }

    @Test
    void missingAsyncJobControlFailsClosedBeforeRunnerAndWorkerRegistration() {
        applicationContext(true, false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunSubmissionService.class)
                                        .doesNotHaveBean(AgentRunResumeCoordinator.class)
                                        .doesNotHaveBean(AgentApprovalExpiryReconciler.class)
                                        .doesNotHaveBean(AgentRunWakeupReconciler.class)
                                        .doesNotHaveBean(AgentRunDeliveryReconciler.class)
                                        .doesNotHaveBean(AgentExecutionPort.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHandler.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHook.class));
    }

    @Test
    void missingPolicyRepositoryFailsClosedBeforeGatewayAndWorkerRegistration() {
        applicationContext(true, true, false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(EffectiveAgentPolicyResolver.class)
                                        .doesNotHaveBean(AgentRuntimeBudgetGuard.class)
                                        .doesNotHaveBean(CapabilityGateway.class)
                                        .doesNotHaveBean(AgentExecutionPort.class)
                                        .doesNotHaveBean(AgentRunAsyncJobHandler.class));
    }

    private static ApplicationContextRunner applicationContext() {
        return applicationContext(true, true);
    }

    private static ApplicationContextRunner applicationContext(
            boolean includeSecurityBridgePorts,
            boolean includeAsyncJobControlPorts) {
        return applicationContext(
                includeSecurityBridgePorts,
                includeAsyncJobControlPorts,
                true);
    }

    private static ApplicationContextRunner applicationContext(
            boolean includeSecurityBridgePorts,
            boolean includeAsyncJobControlPorts,
            boolean includePolicyRepository) {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(
                                        AgentTelemetryConfiguration.class,
                                        AgentSecurityBridgeConfiguration.class,
                                        io.saasforge.agent.autoconfigure.AgentRunDispatchAutoConfiguration.class, AgentApplicationAutoConfiguration.class,
                                        AgentRuntimeAutoConfiguration.class,
                                        AgentRunControlAutoConfiguration.class,
                                        AgentReconciliationAutoConfiguration.class,
                                        AgentScopeAutoConfiguration.class,
                                        AgentScopeToolAutoConfiguration.class,
                                        AgentAsyncJobStatusAutoConfiguration.class,
                                        AgentAsyncJobAutoConfiguration.class))

                        .withBean(
                                AgentProperties.class,
                                AgentRuntimeApplicationContextTest::agentProperties)
                        .withBean(
                                io.saasforge.agent.port.session.AgentSessionLeaseRepository.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.port.session
                                                        .AgentSessionLeaseRepository.class))
                        .withBean(
                                io.saasforge.agent.port.context.AgentSessionSourcePolicy.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.port.context
                                                        .AgentSessionSourcePolicy.class))
                        .withBean(
                                io.saasforge.agent.adapter.persistence.mybatis.runtime
                                        .AgentRunResultMapper.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.adapter.persistence.mybatis
                                                        .runtime.AgentRunResultMapper.class))
                        .withBean(
                                io.saasforge.agent.adapter.persistence.mybatis.runtime
                                        .AgentNativeOutputMapper.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.adapter.persistence.mybatis
                                                        .runtime.AgentNativeOutputMapper.class))
                        .withBean(
                                io.saasforge.agent.adapter.persistence.mybatis.session
                                        .AgentScopeStateMapper.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.adapter.persistence.mybatis
                                                        .session.AgentScopeStateMapper.class))
                        .withBean(
                                io.saasforge.agent.adapter.persistence.mybatis.session
                                        .AgentScopeWorkspaceMapper.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.adapter.persistence.mybatis
                                                        .session.AgentScopeWorkspaceMapper.class))
                        .withBean(
                                AgentThreadRepository.class,
                                () -> mock(AgentThreadRepository.class))
                        .withBean(
                                AgentMessageRepository.class,
                                () -> mock(AgentMessageRepository.class))
                        .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                        .withBean(
                                AgentRunStepRepository.class,
                                () -> mock(AgentRunStepRepository.class))
                        .withBean(
                                AgentToolCallRepository.class,
                                () -> mock(AgentToolCallRepository.class))
                        .withBean(
                                AgentRunEventRepository.class,
                                () -> mock(AgentRunEventRepository.class))
                        .withBean(
                                AgentReleaseRepository.class,
                                () -> mock(AgentReleaseRepository.class))
                        .withBean(
                                AgentSkillReleaseRepository.class,
                                () -> mock(AgentSkillReleaseRepository.class))
                        .withBean(
                                AgentCapabilityRepository.class,
                                () -> mock(AgentCapabilityRepository.class))
                        .withBean(
                                AgentApprovalRepository.class,
                                () -> mock(AgentApprovalRepository.class))
                        .withBean(
                                AgentBudgetRepository.class,
                                () -> mock(AgentBudgetRepository.class))
                        .withBean(
                                AgentPayloadCodec.class,
                                () -> mock(AgentPayloadCodec.class))
                        .withBean(PlatformTransactionManager.class, TestTransactionManager::new)
                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                "agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                        .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                        .withBean(
                                GovernedModelTurnService.class,
                                () -> mock(GovernedModelTurnService.class));

        if (includePolicyRepository) {
            runner =
                    runner.withBean(
                            AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class));
        }

        if (includeSecurityBridgePorts) {
            runner =
                    runner.withBean(
                                    org.mybatis.spring.SqlSessionTemplate.class,
                                    () -> mock(org.mybatis.spring.SqlSessionTemplate.class))
                            .withBean(
                                    RefreshSessionService.class,
                                    () -> mock(RefreshSessionService.class))
                            .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                            .withBean(
                                    IamAuthenticationService.class,
                                    () -> mock(IamAuthenticationService.class));
        }
        if (includeAsyncJobControlPorts) {
            runner =
                    runner.withBean(
                                    AsyncJobControlService.class,
                                    () -> mock(AsyncJobControlService.class))
                            .withBean(AsyncJobScheduler.class, () -> mock(AsyncJobScheduler.class))
                            .withBean(
                                    AsyncJobRepository.class, () -> mock(AsyncJobRepository.class));
        }
        return runner;
    }

    private static AgentProperties agentProperties() {
        AgentProperties properties = new AgentProperties();

        return properties;
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() throws TransactionException {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition)
                throws TransactionException {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) throws TransactionException {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) throws TransactionException {}
    }
}
