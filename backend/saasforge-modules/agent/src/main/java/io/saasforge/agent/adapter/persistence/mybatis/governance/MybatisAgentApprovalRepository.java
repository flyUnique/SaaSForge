package io.saasforge.agent.adapter.persistence.mybatis.governance;

import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimePersistenceSupport;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalConflictException;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentApprovalRepository implements AgentApprovalRepository {

    private static final String APPROVAL_TOOL_CONSTRAINT = "uk_agent_approval_tool_call";
    private static final String DECISION_SLOT_CONSTRAINT = "uk_agent_approval_decision_slot";
    private static final String DECISION_ACTOR_CONSTRAINT = "uk_agent_approval_decision_actor";
    private static final String DECISION_EVENT_CONSTRAINT = "uk_agent_approval_decision_event";

    private final AgentApprovalMapper approvalMapper;
    private final AgentApprovalDecisionMapper decisionMapper;
    private final AgentGovernanceEntityConverter converter;

    public MybatisAgentApprovalRepository(
            AgentApprovalMapper approvalMapper,
            AgentApprovalDecisionMapper decisionMapper,
            AgentGovernanceEntityConverter converter
    ) {
        this.approvalMapper = Objects.requireNonNull(approvalMapper, "approvalMapper must not be null");
        this.decisionMapper = Objects.requireNonNull(decisionMapper, "decisionMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentApproval approval) {
        try {
            approvalMapper.insert(converter.toApprovalEntity(Objects.requireNonNull(approval, "approval must not be null")));
        } catch (DuplicateKeyException ex) {
            if (AgentRuntimePersistenceSupport.isConstraint(ex, APPROVAL_TOOL_CONSTRAINT)) {
                throw new AgentApprovalConflictException("approval already exists for tool call");
            }
            throw ex;
        }
    }

    @Override
    public Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(approvalMapper.selectByIdScope(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(approvalId, "approvalId")
                ))
                .map(converter::toApproval);
    }

    @Override
    public Optional<AgentApproval> findByIdForUpdate(AgentRuntimeScope scope, Long approvalId) {
        AgentRuntimePersistenceSupport.requireActiveTransaction("find approval for update");
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(approvalMapper.selectByIdScopeForUpdate(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(approvalId, "approvalId")
                ))
                .map(converter::toApproval);
    }

    @Override
    public List<AgentApproval> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return approvalMapper.selectPendingByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId")
                )
                .stream()
                .map(converter::toApproval)
                .toList();
    }

    @Override
    public List<AgentApproval> listPending(AgentRuntimeScope scope, long afterIdExclusive, int limit) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return approvalMapper.selectPendingPage(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit)
                )
                .stream()
                .map(converter::toApproval)
                .toList();
    }

    @Override
    public List<AgentApprovalExpiryCandidate> listDueCandidates(
            Instant now,
            Instant afterExpiresAt,
            long afterIdExclusive,
            int limit
    ) {
        return approvalMapper.selectDueCandidates(
                        Objects.requireNonNull(now, "now must not be null"),
                        Objects.requireNonNull(afterExpiresAt, "afterExpiresAt must not be null"),
                        AgentRuntimePersistenceSupport.requireNonNegative(afterIdExclusive, "afterIdExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit)
                )
                .stream()
                .map(converter::toApprovalExpiryCandidate)
                .toList();
    }

    @Override
    public int cancelAllPendingForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return approvalMapper.cancelAllPendingForRun(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                Objects.requireNonNull(cancelledAt, "cancelledAt must not be null")
        );
    }

    @Override
    public void insertDecision(AgentApprovalDecision decision) {
        try {
            decisionMapper.insert(converter.toDecisionEntity(Objects.requireNonNull(decision, "decision must not be null")));
        } catch (DuplicateKeyException ex) {
            if (AgentRuntimePersistenceSupport.isConstraint(ex, DECISION_SLOT_CONSTRAINT)
                    || AgentRuntimePersistenceSupport.isConstraint(ex, DECISION_ACTOR_CONSTRAINT)
                    || AgentRuntimePersistenceSupport.isConstraint(ex, DECISION_EVENT_CONSTRAINT)) {
                throw new AgentApprovalConflictException("approval decision conflicts with an existing decision");
            }
            throw ex;
        }
    }

    @Override
    public Optional<AgentApprovalDecision> findDecisionByEventId(
            AgentRuntimeScope scope,
            String decisionEventId
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(decisionMapper.selectByEventId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requireText(decisionEventId, "decisionEventId")
                ))
                .map(converter::toDecision);
    }

    @Override
    public List<AgentApprovalDecision> findDecisions(AgentRuntimeScope scope, Long approvalId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return decisionMapper.selectByApprovalId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(approvalId, "approvalId")
                )
                .stream()
                .map(converter::toDecision)
                .toList();
    }

    @Override
    public boolean updateIfVersionMatches(AgentApproval next, long expectedVersionNo) {
        AgentApprovalEntity entity = converter.toApprovalEntity(Objects.requireNonNull(next, "next must not be null"));
        return approvalMapper.updateIfVersionMatches(
                entity,
                AgentRuntimePersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }
}
