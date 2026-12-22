package io.saasforge.app.testsupport;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.time.Duration;
import java.util.Set;

/** Complete current native release content for controlled persistence tests. */
public final class AgentReleaseFixtures {
    private AgentReleaseFixtures() { }
    public static AgentReleaseContent content(int maxTurns, long maxMillis) {
        return
                new AgentReleaseContent(
                        AgentExecutionMode.AGENT_LOOP,
                        "fixture",
                        Set.of(AiProviderCapability.MULTI_MESSAGE),
                        "Answer.",
                        AgentDataClassification.CONFIDENTIAL,
                        AgentDataClassification.INTERNAL,
                        new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                        new AgentRetentionPolicy(
                                Duration.ofDays(1),
                                Duration.ofDays(1),
                                Duration.ofDays(1),
                                Duration.ofDays(1)),
                        new AgentTimingPolicy(Duration.ofMinutes(10)),
                        Set.of("agent"),
                        Set.of(PrincipalType.SYS_USER),
                        Set.of(AuthenticationMethod.BEARER),
                        maxTurns,
                        4,
                        1,
                        maxMillis,
                        64000,
                        16000,
                        131072,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE);
    }

}
