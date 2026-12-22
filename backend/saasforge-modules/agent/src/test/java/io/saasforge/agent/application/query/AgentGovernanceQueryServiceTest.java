package io.saasforge.agent.application.query;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.agent.port.governance.AgentUsageAggregateRow;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AgentGovernanceQueryServiceTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-27T13:00:00Z");
    private static final String HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void listsPendingApprovalsFromCurrentScopeWithoutFrozenArguments() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.PENDING));
        approvals.rows.put(7002L, approval(7002L, AgentApprovalStatus.PENDING));
        AgentApprovalQueryService service = new AgentApprovalQueryService(approvals);

        AgentGovernanceViews.ApprovalPage page = service.find(
                securityContext(),
                new AgentGovernanceQueries.Approvals(7000L, 1)
        );

        assertThat(approvals.lastListScope).isEqualTo(SCOPE);
        assertThat(approvals.lastListAfterIdExclusive).isEqualTo(7000L);
        assertThat(approvals.lastListLimit).isEqualTo(2);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().approvalId()).isEqualTo(7001L);
        assertThat(page.items().getFirst().status()).isEqualTo(AgentApprovalStatus.PENDING);
        assertThat(page.items().getFirst().frozenArgumentDigest()).isEqualTo(HASH);
        assertThat(page.nextApprovalId()).isEqualTo(7001L);
    }

    @Test
    void getsApprovalDetailWithDecisionFactsButNoStoredPayload() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.APPROVED));
        approvals.decisions.put(7001L, List.of(decision(8001L, 7001L, AgentApprovalDecisionValue.APPROVE)));
        AgentApprovalQueryService service = new AgentApprovalQueryService(approvals);

        AgentGovernanceViews.ApprovalDetail detail = service.get(securityContext(), 7001L);

        assertThat(detail.approval().approvalId()).isEqualTo(7001L);
        assertThat(detail.approval().frozenArgumentDigest()).isEqualTo(HASH);
        assertThat(detail.decisions()).extracting(AgentGovernanceViews.ApprovalDecisionView::decisionEventId)
                .containsExactly("approval-event-8001");
    }

    @Test
    void usageSummaryDerivesRuntimeScopeAndUsesLedgerAggregationOnly() {
        InMemoryBudgetRepository budgets = new InMemoryBudgetRepository();
        budgets.rows = List.of(new AgentUsageAggregateRow(
                1001L,
                AgentCapabilityRef.of("platform.todo.create", 1),
                "tool.output.bytes",
                AgentBudgetUnit.OUTPUT_BYTE,
                BigDecimal.valueOf(2048),
                2
        ));
        AgentUsageQueryService service = new AgentUsageQueryService(budgets);

        AgentGovernanceViews.UsageSummary summary = service.summarize(
                securityContext(),
                new AgentGovernanceQueries.Usage(
                        NOW.minusSeconds(3600),
                        NOW,
                        1001L,
                        "platform.todo.create",
                        1,
                        50
                )
        );

        assertThat(budgets.lastScope).isEqualTo(SCOPE);
        assertThat(budgets.lastQuery.definitionId()).isEqualTo(1001L);
        assertThat(budgets.lastQuery.capabilityRef()).isEqualTo(AgentCapabilityRef.of("platform.todo.create", 1));
        assertThat(summary.rows()).hasSize(1);
        assertThat(summary.rows().getFirst().totalAmount()).isEqualByComparingTo("2048");
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(SCOPE.tenantId(), "tenant-a", "COMPANY", "Tenant A", 1L),
                new AppContext(SCOPE.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(SCOPE.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("OPS"),
                Set.of("agent:approval:read", "agent:usage:read"),
                List.of(new SecurityDataScope("agent:approval", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-governance-query",
                AuthenticationMethod.BEARER,
                9001L
        );
    }

    private static AgentApproval approval(Long id, AgentApprovalStatus status) {
        return AgentApproval.rehydrate(
                id,
                SCOPE,
                6001L,
                4001L,
                5001L,
                3001L,
                AgentApprovalMode.SINGLE,
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                storedPayload(),
                new AgentPayloadDigest(HASH),
                status,
                1,
                status == AgentApprovalStatus.APPROVED ? 1 : 0,
                NOW.plusSeconds(900),
                NOW.minusSeconds(60),
                null,
                null,
                2L
        );
    }

    private static AgentApprovalDecision decision(
            Long id,
            Long approvalId,
            AgentApprovalDecisionValue value
    ) {
        return new AgentApprovalDecision(
                id,
                SCOPE,
                approvalId,
                "approval-event-" + id,
                1,
                value,
                PrincipalType.SYS_USER,
                601L,
                "safe reason",
                new AgentPayloadDigest(HASH),
                NOW.minusSeconds(10)
        );
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", HASH);
    }

    private static final class InMemoryApprovalRepository implements AgentApprovalRepository {

        private final Map<Long, AgentApproval> rows = new HashMap<>();
        private final Map<Long, List<AgentApprovalDecision>> decisions = new HashMap<>();
        private AgentRuntimeScope lastListScope;
        private long lastListAfterIdExclusive;
        private int lastListLimit;

        @Override
        public void insert(AgentApproval approval) {
            rows.put(approval.id(), approval);
        }

        @Override
        public Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId) {
            return Optional.ofNullable(rows.get(approvalId)).filter(approval -> approval.scope().equals(scope));
        }

        @Override
        public Optional<AgentApproval> findByIdForUpdate(AgentRuntimeScope scope, Long approvalId) {
            return findById(scope, approvalId);
        }

        @Override
        public List<AgentApproval> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
            return List.of();
        }

        @Override
        public List<AgentApproval> listPending(AgentRuntimeScope scope, long afterIdExclusive, int limit) {
            this.lastListScope = scope;
            this.lastListAfterIdExclusive = afterIdExclusive;
            this.lastListLimit = limit;
            return rows.values().stream()
                    .filter(approval -> approval.scope().equals(scope))
                    .filter(approval -> approval.status() == AgentApprovalStatus.PENDING)
                    .filter(approval -> approval.id() > afterIdExclusive)
                    .sorted(java.util.Comparator.comparing(AgentApproval::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<AgentApprovalExpiryCandidate> listDueCandidates(
                Instant now,
                Instant afterExpiresAt,
                long afterIdExclusive,
                int limit
        ) {
            return List.of();
        }

        @Override
        public int cancelAllPendingForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
            return 0;
        }

        @Override
        public void insertDecision(AgentApprovalDecision decision) {
            decisions.merge(decision.approvalId(), List.of(decision), (left, right) -> {
                java.util.ArrayList<AgentApprovalDecision> merged = new java.util.ArrayList<>(left);
                merged.addAll(right);
                return List.copyOf(merged);
            });
        }

        @Override
        public Optional<AgentApprovalDecision> findDecisionByEventId(
                AgentRuntimeScope scope,
                String decisionEventId
        ) {
            return decisions.values().stream()
                    .flatMap(List::stream)
                    .filter(decision -> decision.scope().equals(scope))
                    .filter(decision -> decision.decisionEventId().equals(decisionEventId))
                    .findFirst();
        }

        @Override
        public List<AgentApprovalDecision> findDecisions(AgentRuntimeScope scope, Long approvalId) {
            return decisions.getOrDefault(approvalId, List.of()).stream()
                    .filter(decision -> decision.scope().equals(scope))
                    .toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentApproval next, long expectedVersionNo) {
            rows.put(next.id(), next);
            return true;
        }
    }

    private static final class InMemoryBudgetRepository implements AgentBudgetRepository {

        private List<AgentUsageAggregateRow> rows = List.of();
        private AgentRuntimeScope lastScope;
        private AgentUsageAggregateQuery lastQuery;

        @Override
        public void insertReservation(AgentBudgetReservation reservation) {
        }

        @Override
        public List<AgentBudgetReservation> findReservationGroupForUpdate(
                AgentRuntimeScope scope,
                Long runId,
                String reservationGroupKey
        ) {
            return List.of();
        }

        @Override
        public Optional<AgentBudgetReservation> findReservationForUpdate(AgentRuntimeScope scope, Long reservationId) {
            return Optional.empty();
        }

        @Override
        public boolean updateReservationIfVersionMatches(AgentBudgetReservation next, long expectedVersionNo) {
            return false;
        }

        @Override
        public void appendUsage(AgentUsageLedgerEntry entry) {
        }

        @Override
        public int releaseAllReservedForRun(AgentRuntimeScope scope, Long runId, Instant releasedAt) {
            return 0;
        }

        @Override
        public List<AgentUsageLedgerEntry> listUsageByRun(AgentRuntimeScope scope, Long runId, long afterId, int limit) {
            return List.of();
        }

        @Override
        public List<AgentUsageAggregateRow> summarizeUsage(AgentRuntimeScope scope, AgentUsageAggregateQuery query) {
            this.lastScope = scope;
            this.lastQuery = query;
            return rows;
        }

        @Override
        public java.util.Map<io.saasforge.agent.core.budget.AgentBudgetUnit, java.math.BigDecimal> committedAmounts(
                    io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("runtime reservation totals are not implemented");
            }
    }
}
