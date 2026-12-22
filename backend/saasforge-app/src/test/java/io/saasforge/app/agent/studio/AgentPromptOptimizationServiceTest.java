package io.saasforge.app.agent.studio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiExecutionResult;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

class AgentPromptOptimizationServiceTest {

    @Test
    void returnsSuggestionAndInvocationWithoutPersistingDraft() {
        ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
        SynchronousStructuredAiService ai = mock(SynchronousStructuredAiService.class);
        when(ai.execute(any())).thenReturn(new AiExecutionResult(
                91L, null,
                json.createObjectNode().put("optimizedPrompt", "清晰的新指令").put("explanation", "补充了边界"),
                false
        ));
        AgentPromptOptimizationService service = new AgentPromptOptimizationService(ai, json);

        var result = service.optimize(mock(SecurityContext.class), 7L, "旧指令", "补充边界", "opt-1");

        assertThat(result.invocationId()).isEqualTo(91L);
        assertThat(result.optimizedPrompt()).isEqualTo("清晰的新指令");
        verify(ai).execute(any());
    }
}
