package io.saasforge.agent.application.studio;

import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgentRequiredPortsTest {
    @Test
    void currentDraftServiceRejectsMissingReleaseRepositoryBeforeAcceptingMutations() {
        assertThatThrownBy(() -> new AgentDraftService(mock(AgentDefinitionRepository.class),
                mock(AgentDraftRepository.class), mock(TransactionOperations.class), () -> 11L,
                Clock.systemUTC(), new AgentDraftValidation(), null))
                .isInstanceOf(NullPointerException.class).hasMessage("releases must not be null");
    }
}
