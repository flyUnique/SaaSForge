package io.saasforge.agent.port.governance;

import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface AgentBudgetRepository {

    /** Includes reserved amounts and settled consumption. Call under the owning run lock. */
    Map<AgentBudgetUnit, BigDecimal> committedAmounts(
            AgentRuntimeScope scope, Long runId);

    void insertReservation(AgentBudgetReservation reservation);

    List<AgentBudgetReservation> findReservationGroupForUpdate(
            AgentRuntimeScope scope,
            Long runId,
            String reservationGroupKey);

    Optional<AgentBudgetReservation> findReservationForUpdate(AgentRuntimeScope scope, Long reservationId);

    boolean updateReservationIfVersionMatches(AgentBudgetReservation next, long expectedVersionNo);

    void appendUsage(AgentUsageLedgerEntry entry);

    int releaseAllReservedForRun(AgentRuntimeScope scope, Long runId, Instant releasedAt);

    List<AgentUsageLedgerEntry> listUsageByRun(AgentRuntimeScope scope, Long runId, long afterId, int limit);

    List<AgentUsageAggregateRow> summarizeUsage(AgentRuntimeScope scope, AgentUsageAggregateQuery query);
}
