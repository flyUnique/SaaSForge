package io.saasforge.agent.core.runtime;

import io.saasforge.agent.core.budget.AgentBudgetConflictException;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.error.ApplicationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentBudgetStateTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(202L, 101L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");

    @Test
    void budgetVocabulariesAreExact() {
        assertThat(Arrays.stream(AgentBudgetReservationScope.values()).map(Enum::name))
                .containsExactly("RUN", "MODEL_TURN", "TOOL_CALL");
        assertThat(Arrays.stream(AgentBudgetReservationStatus.values()).map(Enum::name))
                .containsExactly("RESERVED", "UNCERTAIN", "SETTLED", "RELEASED");
        assertThat(Arrays.stream(AgentBudgetUnit.values()).map(Enum::name))
                .containsExactly("MODEL_TURN", "INPUT_TOKEN", "OUTPUT_TOKEN", "TOOL_CALL", "WRITE_ACTION", "WALL_CLOCK_MILLISECOND", "OUTPUT_BYTE");
    }

    @Test
    void reservationUsesGroupDerivedIdempotencyKeyAndTerminalTransitionsAreIdempotent() {
        AgentBudgetReservation reservation = AgentBudgetReservation.reserve(
                9_001L,
                SCOPE,
                3_001L,
                AgentBudgetReservationScope.TOOL_CALL,
                5_001L,
                "group-1",
                AgentBudgetUnit.TOOL_CALL,
                BigDecimal.ONE,
                NOW
        );

        AgentBudgetReservation settled = reservation.settle(new BigDecimal("2"), NOW.plusSeconds(10));
        AgentBudgetReservation released = reservation.release(NOW.plusSeconds(20));

        assertThat(reservation.idempotencyKey()).isEqualTo("group-1:TOOL_CALL");
        assertThat(settled.consumedAmount()).isEqualByComparingTo("2");
        assertThat(settled.status()).isEqualTo(AgentBudgetReservationStatus.SETTLED);
        assertThat(released.release(NOW.plusSeconds(30))).isEqualTo(released);
        assertThatThrownBy(() -> settled.release(NOW.plusSeconds(40)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void negativeUsageAndInvalidAggregateQueryAreRejected() {
        assertThatThrownBy(() -> AgentBudgetReservation.reserve(
                9_001L,
                SCOPE,
                3_001L,
                AgentBudgetReservationScope.RUN,
                3_001L,
                "group-1",
                AgentBudgetUnit.INPUT_TOKEN,
                new BigDecimal("-1"),
                NOW
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");

        assertThatThrownBy(() -> new AgentUsageLedgerEntry(
                10_001L,
                SCOPE,
                3_001L,
                9_001L,
                "model.input",
                AgentBudgetUnit.INPUT_TOKEN,
                new BigDecimal("-1"),
                NOW
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");

        assertThatThrownBy(() -> new AgentUsageAggregateQuery(
                NOW.plusSeconds(10),
                NOW,
                501L,
                AgentCapabilityRef.of("file.parse", 2),
                500
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("occurred");
    }

    @Test
    void budgetConflictExceptionCarriesStableCode() {
        assertThatThrownBy(() -> {
            throw new AgentBudgetConflictException("budget reservation conflict");
        })
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_BUDGET_CONFLICT");
    }
}
