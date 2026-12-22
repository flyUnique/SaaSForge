package io.saasforge.agent.core.runtime;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalConflictException;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentApprovalStateTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(202L, 101L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");

    @Test
    void approvalVocabulariesAreExact() {
        assertThat(Arrays.stream(AgentApprovalStatus.values()).map(Enum::name))
                .containsExactly("PENDING", "APPROVED", "REJECTED", "EXPIRED", "CONSUMED", "CANCELLED");
        assertThat(Arrays.stream(AgentApprovalDecisionValue.values()).map(Enum::name))
                .containsExactly("APPROVE", "REJECT");
    }

    @Test
    void approvalCanBeConsumedOnlyAfterEnoughFrozenDecisions() {
        AgentApproval approval = dualApproval();
        AgentApproval oneDecision = approval.record(approveInSlot(1));

        assertThat(oneDecision.acceptedDecisionCount()).isEqualTo(1);
        assertThat(oneDecision.status()).isEqualTo(AgentApprovalStatus.PENDING);
        assertThatThrownBy(() -> oneDecision.consume(NOW.plusSeconds(20)))
                .isInstanceOf(IllegalStateException.class);

        AgentApproval approved = oneDecision.record(approveInSlot(2));
        AgentApproval consumed = approved.consume(NOW.plusSeconds(30));

        assertThat(approved.status()).isEqualTo(AgentApprovalStatus.APPROVED);
        assertThat(consumed.status()).isEqualTo(AgentApprovalStatus.CONSUMED);
        assertThat(consumed.consumedAt()).isEqualTo(NOW.plusSeconds(30));
        assertThatThrownBy(() -> consumed.record(approveInSlot(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectionImmediatelyTerminalizesApprovalAndNoneModeCannotCreateRow() {
        AgentApproval rejected = dualApproval().record(new AgentApprovalDecision(
                8_002L,
                SCOPE,
                6_001L,
                "decision-event-2",
                1,
                AgentApprovalDecisionValue.REJECT,
                PrincipalType.SYS_USER,
                9_002L,
                "reason digest",
                new AgentPayloadDigest(hexDigest("66")),
                NOW.plusSeconds(10)
        ));

        assertThat(rejected.status()).isEqualTo(AgentApprovalStatus.REJECTED);
        assertThatThrownBy(() -> rejected.consume(NOW.plusSeconds(20)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AgentApproval.create(
                6_002L,
                SCOPE,
                3_001L,
                4_001L,
                5_001L,
                7_001L,
                AgentApprovalMode.NONE,
                AgentCapabilityRiskLevel.READ_ONLY,
                storedPayload(),
                new AgentPayloadDigest(hexDigest("77")),
                NOW.plusSeconds(60),
                NOW
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NONE");
    }

    @Test
    void approvalConflictExceptionCarriesStableCode() {
        assertThatThrownBy(() -> {
            throw new AgentApprovalConflictException("approval already decided");
        })
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_APPROVAL_CONFLICT");
    }

    private static AgentApproval dualApproval() {
        return AgentApproval.create(
                6_001L,
                SCOPE,
                3_001L,
                4_001L,
                5_001L,
                7_001L,
                AgentApprovalMode.DUAL,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                storedPayload(),
                new AgentPayloadDigest(hexDigest("55")),
                NOW.plusSeconds(60),
                NOW
        );
    }

    private static AgentApprovalDecision approveInSlot(int slot) {
        return new AgentApprovalDecision(
                8_000L + slot,
                SCOPE,
                6_001L,
                "decision-event-" + slot,
                slot,
                AgentApprovalDecisionValue.APPROVE,
                PrincipalType.SYS_USER,
                9_000L + slot,
                "approved slot " + slot,
                new AgentPayloadDigest(hexDigest("0" + slot)),
                NOW.plusSeconds(slot)
        );
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", hexDigest("aa"));
    }

    private static String hexDigest(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }
}
