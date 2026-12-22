package io.saasforge.agent.core.policy;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

/** Shared native policy ceilings and content hash; installation and ordinary management use the same contract. */
public final class AgentPolicyDefinitions {
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private AgentPolicyDefinitions() { }
    public static void validate(AgentPolicyContent content, PlatformHardPolicy platformHardPolicy) {
        if (content.executionEnabled() && !platformHardPolicy.executionEnabled()) {
            throw limitViolation("execution cannot be enabled when platform policy disables execution");
        }
        if (content.maxModelTurns() > platformHardPolicy.maxModelTurnsPerRun()
                || content.maxToolCalls() > platformHardPolicy.maxToolCallsPerRun()
                || content.maxWriteActions() > platformHardPolicy.maxWriteActionsPerRun()
                || content.maxWallClockMillis() > platformHardPolicy.maxWallClockMillisPerRun()
                || content.maxInputTokens() > platformHardPolicy.maxInputTokensPerRun()
                || content.maxOutputTokens() > platformHardPolicy.maxOutputTokensPerRun()
                || content.maxOutputBytes() > platformHardPolicy.maxOutputBytesPerRun()) {
            throw limitViolation("policy limits cannot exceed platform hard policy");
        }
        if (content.minimumRiskLevel().rank() < platformHardPolicy.minimumRiskLevel().rank()) {
            throw limitViolation("policy risk floor cannot be looser than platform hard policy");
        }
        if (content.minimumApprovalMode().rank() < platformHardPolicy.minimumApprovalMode().rank()) {
            throw limitViolation("policy approval floor cannot be looser than platform hard policy");
        }
    }

    public static boolean isRelaxation(AgentPolicyContent previous, AgentPolicyContent next) {
        if (previous == null) return false;
        return next == null || next.executionEnabled() && !previous.executionEnabled()
                || next.maxModelTurns() > previous.maxModelTurns() || next.maxToolCalls() > previous.maxToolCalls()
                || next.maxWriteActions() > previous.maxWriteActions() || next.maxWallClockMillis() > previous.maxWallClockMillis()
                || next.maxInputTokens() > previous.maxInputTokens() || next.maxOutputTokens() > previous.maxOutputTokens()
                || next.maxOutputBytes() > previous.maxOutputBytes()
                || next.minimumRiskLevel().rank() < previous.minimumRiskLevel().rank()
                || next.minimumApprovalMode().rank() < previous.minimumApprovalMode().rank();
    }

    public static String contentHash(AgentPolicyContent content) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("executionEnabled", content.executionEnabled());
        node.put("maxModelTurns", content.maxModelTurns());
        node.put("maxToolCalls", content.maxToolCalls());
        node.put("maxWriteActions", content.maxWriteActions());
        node.put("maxWallClockMillis", content.maxWallClockMillis());
        node.put("maxInputTokens", content.maxInputTokens());
        node.put("maxOutputTokens", content.maxOutputTokens());
        node.put("maxOutputBytes", content.maxOutputBytes());
        node.put("minimumRiskLevel", content.minimumRiskLevel().name());
        node.put("minimumApprovalMode", content.minimumApprovalMode().name());
        return AgentCanonicalJson.sha256Hex(node);
    }

    private static ApplicationException limitViolation(String message) {
        return new ApplicationException(ErrorType.BUSINESS,"AGENT_POLICY_LIMIT_VIOLATION",message);
    }
}
