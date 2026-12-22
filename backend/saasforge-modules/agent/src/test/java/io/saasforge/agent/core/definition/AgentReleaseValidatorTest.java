package io.saasforge.agent.core.definition;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentReleaseValidatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void acceptsValidReleaseThatFitsPlatformAndAiRetentionCeilings() {
        AgentReleaseValidator validator = new AgentReleaseValidator(
                platformPolicy(AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE),
                new AiInvocationRetentionPolicy(Duration.ofMinutes(30))
        );

        assertThatCode(() -> validator.validate(validContent()))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsReleaseThatExceedsPlatformCeiling() {
        AgentReleaseValidator validator = new AgentReleaseValidator(
                platformPolicy(AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE),
                new AiInvocationRetentionPolicy(Duration.ofMinutes(30))
        );

        assertThatThrownBy(() -> validator.validate(content(
                6,
                17,
                1,
                Duration.ofMinutes(5).toMillis(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                retentionPolicy(Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                outputSchema()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxToolCalls");
    }

    @Test
    void rejectsRiskOrApprovalBelowPlatformFloor() {
        AgentReleaseValidator validator = new AgentReleaseValidator(
                platformPolicy(AgentCapabilityRiskLevel.BUSINESS_MUTATION, AgentApprovalMode.SINGLE),
                new AiInvocationRetentionPolicy(Duration.ofMinutes(30))
        );

        assertThatThrownBy(() -> validator.validate(validContent()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("minimumRiskLevel");
    }

    @Test
    void rejectsRunLifetimeThatIsNotStrictlyShorterThanGovernedAiRetention() {
        AgentReleaseValidator validator = new AgentReleaseValidator(
                platformPolicy(AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE),
                new AiInvocationRetentionPolicy(Duration.ofMinutes(5))
        );

        assertThatThrownBy(() -> validator.validate(content(
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                retentionPolicy(Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                outputSchema()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("governedResponseRetention");
    }

    @Test
    void rejectsApprovalTtlLongerThanRunLifetime() {
        AgentReleaseValidator validator = new AgentReleaseValidator(
                platformPolicy(AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE),
                new AiInvocationRetentionPolicy(Duration.ofMinutes(30))
        );

        assertThatThrownBy(() -> validator.validate(content(
                6,
                12,
                1,
                Duration.ofMinutes(1).toMillis(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                retentionPolicy(Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                outputSchema()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("approvalTtl");
    }

    @Test
    void releaseContentRejectsNonObjectOutputSchema() {
        assertThatThrownBy(() -> content(
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                retentionPolicy(Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                OBJECT_MAPPER.getNodeFactory().textNode("not-object")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outputSchema");
    }

    private static AgentReleaseContent validContent() {
        return content(
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                retentionPolicy(Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                outputSchema()
        );
    }

    private static AgentReleaseContent content(
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            long maxWallClockMillis,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode,
            AgentRetentionPolicy retentionPolicy,
            AgentTimingPolicy timingPolicy,
            JsonNode outputSchema
    ) {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "gpt-5.6-agent",
                Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                "You are a workflow assistant.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                outputSchema,
                retentionPolicy,
                timingPolicy,
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                maxModelTurns,
                maxToolCalls,
                maxWriteActions,
                maxWallClockMillis,
                64_000L,
                8_000L,
                512_000L,
                minimumRiskLevel,
                minimumApprovalMode
        );
    }

    private static PlatformHardPolicy platformPolicy(
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        return new PlatformHardPolicy(
                true,
                8,
                16,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                retentionPolicy(Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                minimumRiskLevel,
                minimumApprovalMode
        );
    }

    private static AgentRetentionPolicy retentionPolicy(Duration duration) {
        return new AgentRetentionPolicy(duration, duration, duration, duration);
    }

    private static JsonNode outputSchema() {
        return OBJECT_MAPPER.createObjectNode()
                .put("type", "object");
    }
}
