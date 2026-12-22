package io.saasforge.agent.adapter.asynctask;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRunAsyncJobSubmissionTest {
    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsNoncanonicalRunIdWithoutTruncation(Object value) {
        assertThatThrownBy(() -> AgentRunAsyncJobSubmission.parseRunId(Map.of("runId", value)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsProducerPayloadAndRetainsExplicitMetadata() {
        var payload = AgentRunAsyncJobSubmission.payloadFor(Long.MAX_VALUE, Map.of("reason", "resume"));
        assertThat(AgentRunAsyncJobSubmission.parseRunId(payload)).isEqualTo(Long.MAX_VALUE);
        assertThat(AgentRunAsyncJobSubmission.metadata(payload)).containsEntry("reason", "resume");
        assertThat(AgentRunAsyncJobSubmission.parseOnlyRunId(AgentRunAsyncJobSubmission.payloadFor(7L))).isEqualTo(7L);
        assertThatThrownBy(() -> AgentRunAsyncJobSubmission.parseRunId(Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentRunAsyncJobSubmission.parseOnlyRunId(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static java.util.stream.Stream<Object> invalidIds() {
        return java.util.stream.Stream.of(1, 1L, 1.9d, new java.math.BigDecimal("1.9"),
                new java.math.BigInteger("18446744073709551617"), "01", "+1", " 1", "1 ", "0", "-1",
                "9223372036854775808", true, "");
    }
}
