package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.ai.core.AiInvocationAttempt;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationDebugSnapshot;
import io.saasforge.ai.port.AiInvocationDebugRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusAiInvocationDebugRepository implements AiInvocationDebugRepository {

    private final AiInvocationDebugSnapshotMapper snapshots;
    private final AiInvocationAttemptMapper attempts;

    public MybatisPlusAiInvocationDebugRepository(
            AiInvocationDebugSnapshotMapper snapshots,
            AiInvocationAttemptMapper attempts
    ) {
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots must not be null");
        this.attempts = Objects.requireNonNull(attempts, "attempts must not be null");
    }

    @Override
    public void insertSnapshot(AiInvocationDebugSnapshot snapshot) {
        AiInvocationDebugSnapshotEntity entity = new AiInvocationDebugSnapshotEntity();
        entity.id = snapshot.id();
        entity.sourceAppId = snapshot.sourceAppId();
        entity.tenantId = snapshot.tenantId();
        entity.invocationId = snapshot.invocationId();
        entity.requestDigest = snapshot.requestDigest();
        entity.snapshotPayload = snapshot.snapshotPayload();
        entity.createdAt = snapshot.createdAt();
        snapshots.insert(entity);
    }

    @Override
    public void startAttempt(AiInvocationAttempt attempt) {
        AiInvocationAttemptEntity entity = toEntity(attempt);
        attempts.insert(entity);
    }

    @Override
    public void finishAttempt(Long sourceAppId, Long tenantId, Long invocationId, int attemptNo,
            AiInvocationAttemptStatus status, String providerRequestId, String safeErrorCode,
            String summaryPayload, Instant finishedAt) {
        if (status == AiInvocationAttemptStatus.RUNNING) {
            throw new IllegalArgumentException("attempt terminal status must not be RUNNING");
        }
        int changed = attempts.finish(sourceAppId, tenantId, invocationId, attemptNo, status.name(),
                providerRequestId, safeErrorCode, summaryPayload == null ? "{}" : summaryPayload, finishedAt);
        if (changed != 1) {
            throw new IllegalStateException("AI invocation attempt is missing or no longer running");
        }
    }

    @Override
    public Optional<AiInvocationDebugSnapshot> findSnapshot(Long sourceAppId, Long tenantId, Long invocationId) {
        return Optional.ofNullable(snapshots.selectOne(Wrappers.<AiInvocationDebugSnapshotEntity>query()
                        .eq("source_app_id", sourceAppId)
                        .eq("tenant_id", tenantId)
                        .eq("invocation_id", invocationId)))
                .map(this::toDomain);
    }

    @Override
    public List<AiInvocationAttempt> findAttempts(Long sourceAppId, Long tenantId, Long invocationId) {
        return attempts.selectList(Wrappers.<AiInvocationAttemptEntity>query()
                        .eq("source_app_id", sourceAppId)
                        .eq("tenant_id", tenantId)
                        .eq("invocation_id", invocationId)
                        .orderByAsc("attempt_no"))
                .stream().map(this::toDomain).toList();
    }

    private AiInvocationDebugSnapshot toDomain(AiInvocationDebugSnapshotEntity entity) {
        return new AiInvocationDebugSnapshot(entity.id, entity.sourceAppId, entity.tenantId, entity.invocationId,
                entity.requestDigest, entity.snapshotPayload, entity.createdAt);
    }

    private AiInvocationAttempt toDomain(AiInvocationAttemptEntity entity) {
        return new AiInvocationAttempt(entity.id, entity.sourceAppId, entity.tenantId, entity.invocationId,
                entity.attemptNo, AiInvocationAttemptStatus.valueOf(entity.status), entity.providerRequestId,
                entity.safeErrorCode, entity.summaryPayload, entity.startedAt, entity.finishedAt, entity.durationMillis);
    }

    private AiInvocationAttemptEntity toEntity(AiInvocationAttempt attempt) {
        AiInvocationAttemptEntity entity = new AiInvocationAttemptEntity();
        entity.id = attempt.id();
        entity.sourceAppId = attempt.sourceAppId();
        entity.tenantId = attempt.tenantId();
        entity.invocationId = attempt.invocationId();
        entity.attemptNo = attempt.attemptNo();
        entity.status = attempt.status().name();
        entity.providerRequestId = attempt.providerRequestId();
        entity.safeErrorCode = attempt.safeErrorCode();
        entity.summaryPayload = attempt.summaryPayload();
        entity.startedAt = attempt.startedAt();
        entity.finishedAt = attempt.finishedAt();
        entity.durationMillis = attempt.durationMillis();
        return entity;
    }
}
