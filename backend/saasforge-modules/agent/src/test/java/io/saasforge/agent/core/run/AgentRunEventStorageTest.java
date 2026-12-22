package io.saasforge.agent.core.run;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AgentRunEventStorageTest {
    @Test
    void loggingAnEventDoesNotExposeItsStoredAnswerBody() {
        var body = new tools.jackson.databind.json.JsonMapper().createObjectNode().put("body", "private-answer-marker");
        var event = new AgentRunEvent(1L, new AgentRuntimeScope(2L, 3L), 4L, 1L,
                "ANSWER_DELTA", body, Instant.parse("2026-10-01T00:00:00Z"));
        assertThat(event.safePayload().path("body").asText()).isEqualTo("private-answer-marker");
        assertThat(event.toString()).doesNotContain("private-answer-marker");
    }
}
