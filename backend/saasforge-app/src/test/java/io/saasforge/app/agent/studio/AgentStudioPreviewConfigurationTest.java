package io.saasforge.app.agent.studio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import java.time.Clock;
import org.springframework.transaction.support.TransactionOperations;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentStudioPreviewConfigurationTest {

    @Test
    void registersPreviewServiceByDefaultWhenRuntimeDependenciesExist() {
        context()
                .withBean("agentTransactionOperations", TransactionOperations.class, TransactionOperations::withoutTransaction)
                .run(result -> assertThat(result).hasNotFailed().hasSingleBean(AgentPreviewService.class));
    }

    @Test
    void requiresTheSharedAdmissionTransaction() {
        context().run(result -> assertThat(result).hasNotFailed().doesNotHaveBean(AgentPreviewService.class));
    }

    private static ApplicationContextRunner context() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentStudioPreviewConfiguration.class))

                .withBean(AgentDraftMaterializationService.class,
                        () -> mock(AgentDraftMaterializationService.class))
                .withBean(AgentRunSubmissionService.class,
                        () -> mock(AgentRunSubmissionService.class))
                .withBean(AgentReleaseRepository.class,
                        () -> mock(AgentReleaseRepository.class))
                .withBean(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class,
                        () -> mock(io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort.class))
                .withBean(Clock.class, Clock::systemUTC);
    }
}
