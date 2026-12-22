package io.saasforge.agent.config;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties(prefix = "saasforge.agent")
public class AgentProperties {

    private static final int MAX_INLINE_SENSITIVE_PAYLOAD_BYTES = 64 * 1024;
    private static final int MAX_EVENT_PAYLOAD_BYTES = 16 * 1024;
    private static final int MAX_PAGE_OR_BATCH_SIZE = 500;
    private static final long MAX_CONTEXT_BYTES = 1_048_576L;
    private static final int MAX_RUNNER_TRANSITIONS_PER_HANDLER = 1_024;
    private static final int MAX_AGENT_RUN_TECHNICAL_RETRIES = 10;
    private static final Duration MAX_RETENTION_DURATION = Duration.ofDays(365);
    private static final Duration MAX_APPROVAL_TTL = Duration.ofHours(24);

    private int maxInlineSensitivePayloadBytes = MAX_INLINE_SENSITIVE_PAYLOAD_BYTES;
    private int maxEventPayloadBytes = MAX_EVENT_PAYLOAD_BYTES;
    private int maxEventPageSize = MAX_PAGE_OR_BATCH_SIZE;
    private int maxContextMessages = 100;
    private int maxContextToolResults = 100;
    private long maxContextBytes = 262_144L;
    private int maxRunnerTransitionsPerHandler = 256;
    private int agentRunTechnicalRetries = 3;
    private PlatformHardPolicyProperties platformHardPolicy = new PlatformHardPolicyProperties();

    public void validateFoundation() {
        requireBetween(maxInlineSensitivePayloadBytes, 1, MAX_INLINE_SENSITIVE_PAYLOAD_BYTES,
                "maxInlineSensitivePayloadBytes");
        requireBetween(maxEventPayloadBytes, 1, MAX_EVENT_PAYLOAD_BYTES, "maxEventPayloadBytes");
        requireBetween(maxEventPageSize, 1, MAX_PAGE_OR_BATCH_SIZE, "maxEventPageSize");
        requireBetween(maxContextMessages, 1, MAX_PAGE_OR_BATCH_SIZE, "maxContextMessages");
        requireBetween(maxContextToolResults, 1, MAX_PAGE_OR_BATCH_SIZE, "maxContextToolResults");
        requireBetween(maxContextBytes, 1L, MAX_CONTEXT_BYTES, "maxContextBytes");
        requireBetween(maxRunnerTransitionsPerHandler, 1, MAX_RUNNER_TRANSITIONS_PER_HANDLER,
                "maxRunnerTransitionsPerHandler");
        requireBetween(agentRunTechnicalRetries, 0, MAX_AGENT_RUN_TECHNICAL_RETRIES,
                "agentRunTechnicalRetries");
        platformHardPolicy();
    }

    public PlatformHardPolicy platformHardPolicy() {
        return platformHardPolicy.toPolicy();
    }

    public int getMaxInlineSensitivePayloadBytes() {
        return maxInlineSensitivePayloadBytes;
    }

    public void setMaxInlineSensitivePayloadBytes(int maxInlineSensitivePayloadBytes) {
        this.maxInlineSensitivePayloadBytes = maxInlineSensitivePayloadBytes;
    }

    public int getMaxEventPayloadBytes() {
        return maxEventPayloadBytes;
    }

    public void setMaxEventPayloadBytes(int maxEventPayloadBytes) {
        this.maxEventPayloadBytes = maxEventPayloadBytes;
    }

    public int getMaxEventPageSize() {
        return maxEventPageSize;
    }

    public void setMaxEventPageSize(int maxEventPageSize) {
        this.maxEventPageSize = maxEventPageSize;
    }

    public int getMaxContextMessages() {
        return maxContextMessages;
    }

    public void setMaxContextMessages(int maxContextMessages) {
        this.maxContextMessages = maxContextMessages;
    }

    public int getMaxContextToolResults() {
        return maxContextToolResults;
    }

    public void setMaxContextToolResults(int maxContextToolResults) {
        this.maxContextToolResults = maxContextToolResults;
    }

    public long getMaxContextBytes() {
        return maxContextBytes;
    }

    public void setMaxContextBytes(long maxContextBytes) {
        this.maxContextBytes = maxContextBytes;
    }

    public int getMaxRunnerTransitionsPerHandler() {
        return maxRunnerTransitionsPerHandler;
    }

    public void setMaxRunnerTransitionsPerHandler(int maxRunnerTransitionsPerHandler) {
        this.maxRunnerTransitionsPerHandler = maxRunnerTransitionsPerHandler;
    }

    public int getAgentRunTechnicalRetries() {
        return agentRunTechnicalRetries;
    }

    public void setAgentRunTechnicalRetries(int agentRunTechnicalRetries) {
        this.agentRunTechnicalRetries = agentRunTechnicalRetries;
    }

    public PlatformHardPolicyProperties getPlatformHardPolicy() {
        return platformHardPolicy;
    }

    public void setPlatformHardPolicy(PlatformHardPolicyProperties platformHardPolicy) {
        this.platformHardPolicy = platformHardPolicy == null
                ? new PlatformHardPolicyProperties()
                : platformHardPolicy;
    }

    private static void requireBetween(int value, int min, int max, String field) {
        if (value < min || value > max) {
            throw new IllegalArgumentException("agent " + field + " must be between " + min + " and " + max);
        }
    }

    private static void requireBetween(long value, long min, long max, String field) {
        if (value < min || value > max) {
            throw new IllegalArgumentException("agent " + field + " must be between " + min + " and " + max);
        }
    }

    private static void requireMax(Duration duration, Duration max, String field) {
        Objects.requireNonNull(duration, "agent " + field + " must not be null");
        if (duration.compareTo(max) > 0) {
            throw new IllegalArgumentException("agent " + field + " exceeds maximum " + max);
        }
    }

    public static class PlatformHardPolicyProperties {

        private boolean executionEnabled;
        private int maxModelTurnsPerRun = 8;
        private int maxToolCallsPerRun = 16;
        private int maxWriteActionsPerRun = 3;
        private long maxWallClockMillisPerRun = Duration.ofMinutes(10).toMillis();
        private long maxInputTokensPerRun = 128_000L;
        private long maxOutputTokensPerRun = 16_000L;
        private long maxOutputBytesPerRun = 1_048_576L;
        private Retention maximumRetentionPolicy = new Retention();
        private Timing maximumTimingPolicy = new Timing();
        private AgentCapabilityRiskLevel minimumRiskLevel = AgentCapabilityRiskLevel.READ_ONLY;
        private AgentApprovalMode minimumApprovalMode = AgentApprovalMode.NONE;

        public PlatformHardPolicy toPolicy() {
            AgentRetentionPolicy retention = maximumRetentionPolicy.toPolicy();
            AgentTimingPolicy timing = maximumTimingPolicy.toPolicy();
            requireMax(retention.messageContent(), MAX_RETENTION_DURATION, "messageContent");
            requireMax(retention.toolArguments(), MAX_RETENTION_DURATION, "toolArguments");
            requireMax(retention.toolResult(), MAX_RETENTION_DURATION, "toolResult");
            requireMax(retention.approvalFrozenArguments(), MAX_RETENTION_DURATION, "approvalFrozenArguments");
            requireMax(timing.approvalTtl(), MAX_APPROVAL_TTL, "approvalTtl");
            return new PlatformHardPolicy(
                    executionEnabled,
                    maxModelTurnsPerRun,
                    maxToolCallsPerRun,
                    maxWriteActionsPerRun,
                    maxWallClockMillisPerRun,
                    maxInputTokensPerRun,
                    maxOutputTokensPerRun,
                    maxOutputBytesPerRun,
                    retention,
                    timing,
                    minimumRiskLevel,
                    minimumApprovalMode
            );
        }

        public boolean isExecutionEnabled() {
            return executionEnabled;
        }

        public void setExecutionEnabled(boolean executionEnabled) {
            this.executionEnabled = executionEnabled;
        }

        public int getMaxModelTurnsPerRun() {
            return maxModelTurnsPerRun;
        }

        public void setMaxModelTurnsPerRun(int maxModelTurnsPerRun) {
            this.maxModelTurnsPerRun = maxModelTurnsPerRun;
        }

        public int getMaxToolCallsPerRun() {
            return maxToolCallsPerRun;
        }

        public void setMaxToolCallsPerRun(int maxToolCallsPerRun) {
            this.maxToolCallsPerRun = maxToolCallsPerRun;
        }

        public int getMaxWriteActionsPerRun() {
            return maxWriteActionsPerRun;
        }

        public void setMaxWriteActionsPerRun(int maxWriteActionsPerRun) {
            this.maxWriteActionsPerRun = maxWriteActionsPerRun;
        }

        public long getMaxWallClockMillisPerRun() {
            return maxWallClockMillisPerRun;
        }

        public void setMaxWallClockMillisPerRun(long maxWallClockMillisPerRun) {
            this.maxWallClockMillisPerRun = maxWallClockMillisPerRun;
        }

        public long getMaxInputTokensPerRun() {
            return maxInputTokensPerRun;
        }

        public void setMaxInputTokensPerRun(long maxInputTokensPerRun) {
            this.maxInputTokensPerRun = maxInputTokensPerRun;
        }

        public long getMaxOutputTokensPerRun() {
            return maxOutputTokensPerRun;
        }

        public void setMaxOutputTokensPerRun(long maxOutputTokensPerRun) {
            this.maxOutputTokensPerRun = maxOutputTokensPerRun;
        }

        public long getMaxOutputBytesPerRun() {
            return maxOutputBytesPerRun;
        }

        public void setMaxOutputBytesPerRun(long maxOutputBytesPerRun) {
            this.maxOutputBytesPerRun = maxOutputBytesPerRun;
        }

        public Retention getMaximumRetentionPolicy() {
            return maximumRetentionPolicy;
        }

        public void setMaximumRetentionPolicy(Retention maximumRetentionPolicy) {
            this.maximumRetentionPolicy = maximumRetentionPolicy == null ? new Retention() : maximumRetentionPolicy;
        }

        public Timing getMaximumTimingPolicy() {
            return maximumTimingPolicy;
        }

        public void setMaximumTimingPolicy(Timing maximumTimingPolicy) {
            this.maximumTimingPolicy = maximumTimingPolicy == null ? new Timing() : maximumTimingPolicy;
        }

        public AgentCapabilityRiskLevel getMinimumRiskLevel() {
            return minimumRiskLevel;
        }

        public void setMinimumRiskLevel(AgentCapabilityRiskLevel minimumRiskLevel) {
            this.minimumRiskLevel = minimumRiskLevel;
        }

        public AgentApprovalMode getMinimumApprovalMode() {
            return minimumApprovalMode;
        }

        public void setMinimumApprovalMode(AgentApprovalMode minimumApprovalMode) {
            this.minimumApprovalMode = minimumApprovalMode;
        }
    }

    public static class Retention {

        private Duration messageContent = Duration.ofDays(30);
        private Duration toolArguments = Duration.ofDays(30);
        private Duration toolResult = Duration.ofDays(30);
        private Duration approvalFrozenArguments = Duration.ofDays(30);

        private AgentRetentionPolicy toPolicy() {
            return new AgentRetentionPolicy(
                    messageContent,
                    toolArguments,
                    toolResult,
                    approvalFrozenArguments
            );
        }

        public Duration getMessageContent() {
            return messageContent;
        }

        public void setMessageContent(Duration messageContent) {
            this.messageContent = messageContent;
        }

        public Duration getToolArguments() {
            return toolArguments;
        }

        public void setToolArguments(Duration toolArguments) {
            this.toolArguments = toolArguments;
        }

        public Duration getToolResult() {
            return toolResult;
        }

        public void setToolResult(Duration toolResult) {
            this.toolResult = toolResult;
        }

        public Duration getApprovalFrozenArguments() {
            return approvalFrozenArguments;
        }

        public void setApprovalFrozenArguments(Duration approvalFrozenArguments) {
            this.approvalFrozenArguments = approvalFrozenArguments;
        }
    }

    public static class Timing {

        private Duration approvalTtl = Duration.ofMinutes(15);

        private AgentTimingPolicy toPolicy() {
            return new AgentTimingPolicy(approvalTtl);
        }

        public Duration getApprovalTtl() {
            return approvalTtl;
        }

        public void setApprovalTtl(Duration approvalTtl) {
            this.approvalTtl = approvalTtl;
        }
    }
}
