package io.saasforge.agent.core.policy;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformHardPolicyTest {

    @Test
    void executionDisabledIsAValidGlobalKillSwitch() {
        PlatformHardPolicy policy = validPolicy(false);

        assertThat(policy.executionEnabled()).isFalse();
        assertThat(policy.maximumRetentionPolicy().messageContent()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void rejectsNonPositiveCeilingsAndDurations() {
        assertThatThrownBy(() -> new AgentTimingPolicy(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("approvalTtl");

        assertThatThrownBy(() -> new PlatformHardPolicy(
                true,
                0,
                1,
                1,
                1L,
                1L,
                1L,
                1L,
                validRetention(),
                validTiming(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxModelTurnsPerRun");
    }

    @Test
    void riskAndApprovalFloorsOnlyTightenByExplicitRank() {
        assertThat(AgentCapabilityRiskLevel.READ_ONLY.rank()).isLessThan(AgentCapabilityRiskLevel.REVERSIBLE_WRITE.rank());
        assertThat(AgentCapabilityRiskLevel.REVERSIBLE_WRITE.rank()).isLessThan(AgentCapabilityRiskLevel.BUSINESS_MUTATION.rank());
        assertThat(AgentCapabilityRiskLevel.BUSINESS_MUTATION.rank()).isLessThan(AgentCapabilityRiskLevel.IRREVERSIBLE_HIGH_RISK.rank());
        assertThat(AgentCapabilityRiskLevel.READ_ONLY.tightestWith(AgentCapabilityRiskLevel.BUSINESS_MUTATION))
                .isEqualTo(AgentCapabilityRiskLevel.BUSINESS_MUTATION);

        assertThat(AgentApprovalMode.NONE.rank()).isLessThan(AgentApprovalMode.SINGLE.rank());
        assertThat(AgentApprovalMode.SINGLE.rank()).isLessThan(AgentApprovalMode.DUAL.rank());
        assertThat(AgentApprovalMode.NONE.tightestWith(AgentApprovalMode.DUAL))
                .isEqualTo(AgentApprovalMode.DUAL);
    }

    @Test
    void rejectsMissingTypedPoliciesAndFloors() {
        assertThatThrownBy(() -> new PlatformHardPolicy(
                true,
                1,
                1,
                1,
                1L,
                1L,
                1L,
                1L,
                null,
                validTiming(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        ))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("maximumRetentionPolicy");
    }

    private static PlatformHardPolicy validPolicy(boolean executionEnabled) {
        return new PlatformHardPolicy(
                executionEnabled,
                8,
                16,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                validRetention(),
                validTiming(),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentRetentionPolicy validRetention() {
        return new AgentRetentionPolicy(
                Duration.ofDays(30),
                Duration.ofDays(30),
                Duration.ofDays(30),
                Duration.ofDays(30)
        );
    }

    private static AgentTimingPolicy validTiming() {
        return new AgentTimingPolicy(Duration.ofMinutes(15));
    }
}
