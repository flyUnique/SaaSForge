package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.run.AgentRunReplayMode;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import io.saasforge.security.PrincipalType;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentRunReplayRepository implements AgentRunReplayRepository {
    private final AgentRunReplayMapper mapper;

    public MybatisAgentRunReplayRepository(AgentRunReplayMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public void insert(AgentRunReplay replay) {
        AgentRunReplayEntity entity = new AgentRunReplayEntity();
        entity.id = replay.id();
        entity.sourceAppId = replay.scope().sourceAppId();
        entity.tenantId = replay.scope().tenantId();
        entity.sourceRunId = replay.sourceRunId();
        entity.replayRunId = replay.replayRunId();
        entity.replayMode = replay.mode().name();
        entity.idempotencyKey = replay.idempotencyKey();
        entity.requestedByType = replay.requestedByType().name();
        entity.requestedById = replay.requestedById();
        entity.createdAt = replay.createdAt();
        mapper.insert(entity);
    }

    @Override
    public Optional<AgentRunReplay> findBySourceAndIdempotencyKey(
            AgentRuntimeScope scope, Long sourceRunId, String idempotencyKey) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.<AgentRunReplayEntity>query()
                        .eq("source_app_id", scope.sourceAppId())
                        .eq("tenant_id", scope.tenantId())
                        .eq("source_run_id", sourceRunId)
                        .eq("idempotency_key", idempotencyKey)))
                .map(this::domain);
    }

    @Override
    public List<AgentRunReplay> findByRun(AgentRuntimeScope scope, Long runId) {
        return mapper.selectList(Wrappers.<AgentRunReplayEntity>query()
                        .eq("source_app_id", scope.sourceAppId())
                        .eq("tenant_id", scope.tenantId())
                        .and(query -> query.eq("source_run_id", runId).or().eq("replay_run_id", runId))
                        .orderByDesc("created_at").orderByDesc("id"))
                .stream().map(this::domain).toList();
    }

    private AgentRunReplay domain(AgentRunReplayEntity entity) {
        return new AgentRunReplay(entity.id, new AgentRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sourceRunId, entity.replayRunId, AgentRunReplayMode.valueOf(entity.replayMode),
                entity.idempotencyKey, PrincipalType.valueOf(entity.requestedByType), entity.requestedById,
                entity.createdAt);
    }
}
