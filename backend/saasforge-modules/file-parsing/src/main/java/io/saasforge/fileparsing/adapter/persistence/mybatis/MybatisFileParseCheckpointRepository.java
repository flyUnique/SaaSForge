package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseCheckpointRepository implements FileParseCheckpointRepository {

    private final FileParseCheckpointMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseCheckpointRepository(FileParseCheckpointMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(FileParseCheckpoint checkpoint) {
        mapper.insert(converter.toCheckpointEntity(checkpoint));
    }

    @Override
    public Optional<FileParseCheckpoint> findOpen(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseCheckpointEntity>()
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .eq("state", FileParseCheckpointState.OPEN.name())))
                .map(converter::toCheckpoint);
    }

    @Override
    public Optional<FileParseCheckpoint> findLatestByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseCheckpointEntity>()
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .orderByDesc("created_at", "checkpoint_id")
                .last("limit 1")))
                .map(converter::toCheckpoint);
    }

    @Override
    public Optional<FileParseCheckpoint> findLatestByType(
            Long tenantId, Long sourceAppId, Long requestId, FileParseCheckpointType checkpointType
    ) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseCheckpointEntity>()
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .eq("checkpoint_type", Objects.requireNonNull(checkpointType, "checkpointType must not be null").name())
                .orderByDesc("created_at", "checkpoint_id")
                .last("limit 1")))
                .map(converter::toCheckpoint);
    }

    @Override
    public List<FileParseCheckpoint> findLatestByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        if (ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectLatestByRequestIds(
                        FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"),
                        FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"),
                        ids
                ).stream()
                .map(converter::toCheckpoint)
                .toList();
    }

    @Override
    public boolean compareAndResolveCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            FileParseCheckpointState nextState,
            String actorType,
            Long actorId,
            Instant resolvedAt,
            Map<String, Object> safeSummary
    ) {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (nextState == null || nextState == FileParseCheckpointState.OPEN) {
            throw new IllegalArgumentException("nextState must be a resolved checkpoint state");
        }
        if (!"SYS_USER".equals(actorType) && !"CUSTOMER".equals(actorType)) {
            throw new IllegalArgumentException("checkpoint resolver must be a SYS_USER or CUSTOMER");
        }
        Map<String, Object> requiredSafeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        return mapper.compareAndResolveCheckpoint(
                FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"),
                FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"),
                FileParseWorkspaceRepositorySupport.requireId(checkpointId, "checkpointId"),
                versionNo,
                versionNo + 1,
                nextState.name(),
                actorType,
                FileParseWorkspaceRepositorySupport.requireId(actorId, "actorId"),
                Objects.requireNonNull(resolvedAt, "resolvedAt must not be null"),
                converter.writeJsonValue(requiredSafeSummary)
        ) == 1;
    }

    @Override
    public boolean compareAndResolveSystemCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            FileParseCheckpointState nextState,
            String executionRef,
            Instant resolvedAt,
            Map<String, Object> safeSummary
    ) {
        if (versionNo < 0 || nextState == null || nextState == FileParseCheckpointState.OPEN) {
            throw new IllegalArgumentException("resolved system checkpoint state and version must be valid");
        }
        if (executionRef == null || executionRef.isBlank()) {
            throw new IllegalArgumentException("executionRef must not be blank");
        }
        Map<String, Object> requiredSafeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        return mapper.compareAndResolveSystemCheckpoint(
                FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"),
                FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"),
                FileParseWorkspaceRepositorySupport.requireId(checkpointId, "checkpointId"),
                versionNo,
                versionNo + 1,
                nextState.name(),
                executionRef,
                Objects.requireNonNull(resolvedAt, "resolvedAt must not be null"),
                converter.writeJsonValue(requiredSafeSummary)
        ) == 1;
    }
}
