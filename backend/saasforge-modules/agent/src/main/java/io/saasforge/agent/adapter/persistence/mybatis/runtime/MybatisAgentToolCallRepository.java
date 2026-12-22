package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolTerminalizationSummary;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentToolCallRepository implements AgentToolCallRepository {

    private final AgentToolCallMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentToolCallRepository(
            AgentToolCallMapper mapper,
            AgentRuntimeEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public boolean hasUncertainCall(AgentRuntimeScope scope, Long runId) {
        return mapper.hasUncertainCall(scope.tenantId(), scope.sourceAppId(), runId);
    }

    @Override
    public Optional<AgentToolCall> findBySdkToolCallId(
            AgentRuntimeScope scope, Long runId, String sdkToolCallId) {
        return Optional.ofNullable(
                        mapper.selectBySdkToolCallId(
                                scope.tenantId(), scope.sourceAppId(), runId, sdkToolCallId))
                .map(converter::toToolCall);
    }

    @Override
    public void insert(AgentToolCall toolCall) {
        mapper.insert(
                converter.toToolCallEntity(
                        Objects.requireNonNull(toolCall, "toolCall must not be null")));
    }

    @Override
    public Optional<AgentToolCall> findById(AgentRuntimeScope scope, Long toolCallId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScope(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(toolCallId, "toolCallId")
                ))
                .map(converter::toToolCall);
    }

    @Override
    public Optional<AgentToolCall> findByIdForUpdate(AgentRuntimeScope scope, Long toolCallId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScopeForUpdate(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(toolCallId, "toolCallId")
                ))
                .map(converter::toToolCall);
    }

    @Override
    public List<AgentToolCall> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.selectPendingByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId")
                )
                .stream()
                .map(converter::toToolCall)
                .toList();
    }

    @Override
    public List<AgentToolCall> findByRunId(
            AgentRuntimeScope scope,
            Long runId,
            long afterIdExclusive,
            int limit
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper
                .selectByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireNonNegative(
                                afterIdExclusive, "afterIdExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit))
                .stream()
                .map(converter::toToolCall)
                .toList();
    }

    @Override
    public Optional<AgentToolCall> findTerminalByIdempotencyKey(
            AgentRuntimeScope scope,
            Long runId,
            String idempotencyKey
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectTerminalByIdempotencyKey(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireText(idempotencyKey, "idempotencyKey")
                ))
                .map(converter::toToolCall);
    }

    @Override
    public boolean updateIfVersionMatches(AgentToolCall next, long expectedVersionNo) {
        AgentToolCallEntity entity =
                converter.toToolCallEntity(Objects.requireNonNull(next, "next must not be null"));
        return mapper.updateIfVersionMatches(
                        entity,
                        AgentRuntimePersistenceSupport.requireNonNegative(
                                expectedVersionNo, "expectedVersionNo"))
                == 1;
    }

    @Override
    public AgentToolTerminalizationSummary terminalizeAllActiveForRun(
            AgentRuntimeScope scope,
            Long runId,
            Instant terminalAt,
            String safeReasonCode
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        Long requiredRunId = AgentRuntimePersistenceSupport.requirePositive(runId, "runId");
        Instant requiredTerminalAt =
                Objects.requireNonNull(terminalAt, "terminalAt must not be null");
        String requiredReasonCode =
                AgentRuntimePersistenceSupport.requireText(safeReasonCode, "safeReasonCode");
        List<Long> executingIds = mapper.selectExecutingIdsForRun(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                requiredRunId
        );
        int cancelledCount = mapper.cancelAllActiveBeforeExecution(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                requiredRunId,
                requiredTerminalAt,
                requiredReasonCode
        );
        mapper.markExecutingUnknownForRun(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                requiredRunId,
                requiredTerminalAt,
                requiredReasonCode
        );
        return new AgentToolTerminalizationSummary(cancelledCount, executingIds);
    }
}
