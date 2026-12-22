package io.saasforge.agent.adapter.persistence.mybatis.governance;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AgentGovernanceEntityConverterTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(990101L, 1L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");

    private final AgentGovernanceEntityConverter converter = new AgentGovernanceEntityConverter();

    @Test
    void approvalRoundTripPreservesScopeStatusFrozenPayloadDigestAndAsyncJobFromRunProjection() {
        AgentApproval approval = AgentApproval.create(
                        601001L,
                        SCOPE,
                        501001L,
                        502001L,
                        503001L,
                        700001L,
                        AgentApprovalMode.SINGLE,
                        AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                        storedPayload("aa"),
                        digest("aa"),
                        NOW.plusSeconds(60),
                        NOW
                )
                .record(decision(701001L, "decision-event-1", 1, AgentApprovalDecisionValue.APPROVE))
                .consume(NOW.plusSeconds(30));

        AgentApprovalEntity row = converter.toApprovalEntity(approval);
        row.asyncJobId = 700001L;
        AgentApproval restored = converter.toApproval(row);

        assertThat(row.tenantId).isEqualTo(SCOPE.tenantId());
        assertThat(row.sourceAppId).isEqualTo(SCOPE.sourceAppId());
        assertThat(row.status).isEqualTo("CONSUMED");
        assertThat(row.decidedAt).isEqualTo(NOW.plusSeconds(30));
        assertThat(row.consumedAt).isEqualTo(NOW.plusSeconds(30));
        assertThat(row.frozenArgumentsDigest).isEqualTo(hex("aa"));
        assertThat(restored.id()).isEqualTo(approval.id());
        assertThat(restored.asyncJobId()).isEqualTo(700001L);
        assertThat(restored.status()).isEqualTo(AgentApprovalStatus.CONSUMED);
        assertThat(restored.storedFrozenArguments().digest()).isEqualTo(hex("aa"));
        assertThat(restored.frozenArgumentFingerprint()).isEqualTo(digest("aa"));
    }

    @Test
    void decisionEventKeyIsStoredAsStableStringAndToolCallBudgetDoesNotRequireDuplicatedStepId() {
        AgentApprovalDecision decision = decision(
                701001L,
                "human-approval:tenant-990101:request-42",
                1,
                AgentApprovalDecisionValue.REJECT,
                new AgentPayloadDigest(hex("de"))
        );
        AgentApprovalDecisionEntity decisionRow = converter.toDecisionEntity(decision);

        AgentBudgetReservation toolReservation = AgentBudgetReservation.reserve(
                801001L,
                SCOPE,
                501001L,
                AgentBudgetReservationScope.TOOL_CALL,
                503001L,
                "tool-call-budget",
                AgentBudgetUnit.TOOL_CALL,
                new BigDecimal("1.000000"),
                NOW
        );
        AgentBudgetReservationEntity reservationRow = converter.toReservationEntity(toolReservation);
        AgentBudgetReservation restoredReservation = converter.toReservation(reservationRow);

        AgentUsageLedgerEntry usage = new AgentUsageLedgerEntry(
                901001L,
                SCOPE,
                501001L,
                801001L,
                "tool.call",
                AgentBudgetUnit.TOOL_CALL,
                new BigDecimal("1.000000"),
                NOW.plusSeconds(5)
        );
        AgentUsageLedgerEntity usageRow = converter.toUsageEntity(usage);

        assertThat(decisionRow.decisionEventId).isEqualTo("human-approval:tenant-990101:request-42");
        assertThat(converter.toDecision(decisionRow)).isEqualTo(decision);
        assertThat(reservationRow.reservationScope).isEqualTo("TOOL_CALL");
        assertThat(reservationRow.runStepId).isNull();
        assertThat(reservationRow.toolCallId).isEqualTo(503001L);
        assertThat(restoredReservation.scopeRefId()).isEqualTo(503001L);
        assertThat(restoredReservation.status()).isEqualTo(AgentBudgetReservationStatus.RESERVED);
        assertThat(usageRow.idempotencyKey).isEqualTo("usage:901001");
        assertThat(converter.toUsage(usageRow)).isEqualTo(usage);
    }

    private static AgentApprovalDecision decision(
            Long id,
            String eventId,
            int slot,
            AgentApprovalDecisionValue value
    ) {
        return decision(id, eventId, slot, value, digest("dd"));
    }

    private static AgentApprovalDecision decision(
            Long id,
            String eventId,
            int slot,
            AgentApprovalDecisionValue value,
            AgentPayloadDigest digest
    ) {
        return new AgentApprovalDecision(
                id,
                SCOPE,
                601001L,
                eventId,
                slot,
                value,
                PrincipalType.SYS_USER,
                9001L,
                "safe reason",
                digest,
                NOW.plusSeconds(slot)
        );
    }

    private static AgentStoredPayload storedPayload(String digestPrefix) {
        return new AgentStoredPayload("{}", hex(digestPrefix));
    }

    private static AgentPayloadDigest digest(String prefix) {
        return new AgentPayloadDigest(hex(prefix));
    }

    private static String hex(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }
}
