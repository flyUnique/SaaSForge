package io.saasforge.agent.adapter.persistence.mybatis.governance;

import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimePersistenceSupport;
import io.saasforge.agent.core.budget.AgentBudgetConflictException;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.agent.port.governance.AgentUsageAggregateRow;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentBudgetRepository implements AgentBudgetRepository {

    private static final String RESERVATION_GROUP_CONSTRAINT = "uk_agent_budget_reservation_group_unit";
    private static final String RESERVATION_IDEMPOTENCY_CONSTRAINT = "uk_agent_budget_reservation_idempotency";
    private static final String USAGE_IDEMPOTENCY_CONSTRAINT = "uk_agent_usage_ledger_idempotency";

    private final AgentBudgetReservationMapper reservationMapper;
    private final AgentUsageLedgerMapper usageMapper;
    private final AgentGovernanceEntityConverter converter;

    public MybatisAgentBudgetRepository(
            AgentBudgetReservationMapper reservationMapper,
            AgentUsageLedgerMapper usageMapper,
            AgentGovernanceEntityConverter converter
    ) {
        this.reservationMapper = Objects.requireNonNull(reservationMapper, "reservationMapper must not be null");
        this.usageMapper = Objects.requireNonNull(usageMapper, "usageMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Map<AgentBudgetUnit, BigDecimal> committedAmounts(
            AgentRuntimeScope scope, Long runId) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("read committed runtime budget");
        AgentRuntimeScope required = AgentRuntimePersistenceSupport.requireScope(scope);
        var totals = new EnumMap<AgentBudgetUnit, BigDecimal>(
                AgentBudgetUnit.class);
        reservationMapper.selectCommittedByRun(required.tenantId(), required.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(runId, "runId"))
                .forEach(row -> totals.put(AgentBudgetUnit.valueOf(row.budgetUnit),
                        row.reservedAmount));
        return Map.copyOf(totals);
    }

    @Override
    public void insertReservation(AgentBudgetReservation reservation) {
        try {
            reservationMapper.insert(converter.toReservationEntity(Objects.requireNonNull(reservation, "reservation must not be null")));
        } catch (DuplicateKeyException ex) {
            if (AgentRuntimePersistenceSupport.isConstraint(ex, RESERVATION_GROUP_CONSTRAINT)
                    || AgentRuntimePersistenceSupport.isConstraint(ex, RESERVATION_IDEMPOTENCY_CONSTRAINT)) {
                throw new AgentBudgetConflictException("budget reservation conflicts with an existing reservation");
            }
            throw ex;
        }
    }

    @Override
    public List<AgentBudgetReservation> findReservationGroupForUpdate(
            AgentRuntimeScope scope,
            Long runId,
            String reservationGroupKey
    ) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("find budget reservation group for update");
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return reservationMapper.selectGroupForUpdate(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireText(reservationGroupKey, "reservationGroupKey")
                )
                .stream()
                .map(converter::toReservation)
                .toList();
    }

    @Override
    public Optional<AgentBudgetReservation> findReservationForUpdate(AgentRuntimeScope scope, Long reservationId) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("find budget reservation for update");
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(reservationMapper.selectByIdScopeForUpdate(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(reservationId, "reservationId")
                ))
                .map(converter::toReservation);
    }

    @Override
    public boolean updateReservationIfVersionMatches(AgentBudgetReservation next, long expectedVersionNo) {
        AgentBudgetReservationEntity entity = converter.toReservationEntity(Objects.requireNonNull(next, "next must not be null"));
        return reservationMapper.updateIfVersionMatches(
                entity,
                AgentRuntimePersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    @Override
    public void appendUsage(AgentUsageLedgerEntry entry) {
        try {
            int inserted = usageMapper.insertFromReservation(converter.toUsageEntity(Objects.requireNonNull(entry, "entry must not be null")));
            if (inserted != 1) {
                throw new AgentBudgetConflictException("budget reservation does not exist for usage entry");
            }
        } catch (DuplicateKeyException ex) {
            if (AgentRuntimePersistenceSupport.isConstraint(ex, USAGE_IDEMPOTENCY_CONSTRAINT)) {
                throw new AgentBudgetConflictException("usage ledger entry already exists");
            }
            throw ex;
        }
    }

    @Override
    public int releaseAllReservedForRun(AgentRuntimeScope scope, Long runId, Instant releasedAt) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return reservationMapper.releaseAllReservedForRun(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                Objects.requireNonNull(releasedAt, "releasedAt must not be null")
        );
    }

    @Override
    public List<AgentUsageLedgerEntry> listUsageByRun(
            AgentRuntimeScope scope,
            Long runId,
            long afterId,
            int limit
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return usageMapper.selectByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireNonNegative(afterId, "afterId"),
                        AgentRuntimePersistenceSupport.capLimit(limit)
                )
                .stream()
                .map(converter::toUsage)
                .toList();
    }

    @Override
    public List<AgentUsageAggregateRow> summarizeUsage(
            AgentRuntimeScope scope,
            AgentUsageAggregateQuery query
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        AgentUsageAggregateQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        AgentCapabilityRef capabilityRef = requiredQuery.capabilityRef();
        return usageMapper.summarizeUsage(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredQuery.occurredFromInclusive(),
                        requiredQuery.occurredToExclusive(),
                        requiredQuery.definitionId(),
                        capabilityRef == null ? null : capabilityRef.capabilityCode(),
                        capabilityRef == null ? null : capabilityRef.capabilityVersion(),
                        AgentRuntimePersistenceSupport.capLimit(requiredQuery.limit())
                )
                .stream()
                .map(converter::toAggregateRow)
                .toList();
    }
}
