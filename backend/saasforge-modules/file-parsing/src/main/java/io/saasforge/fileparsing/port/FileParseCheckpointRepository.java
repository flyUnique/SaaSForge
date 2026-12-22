package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface FileParseCheckpointRepository {

    void save(FileParseCheckpoint checkpoint);

    Optional<FileParseCheckpoint> findOpen(Long tenantId, Long sourceAppId, Long requestId);

    Optional<FileParseCheckpoint> findLatestByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    Optional<FileParseCheckpoint> findLatestByType(
            Long tenantId, Long sourceAppId, Long requestId, FileParseCheckpointType checkpointType);

    List<FileParseCheckpoint> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            List<Long> requestIds
    );

    boolean compareAndResolveCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            FileParseCheckpointState nextState,
            String actorType,
            Long actorId,
            Instant resolvedAt,
            Map<String, Object> safeSummary
    );

    boolean compareAndResolveSystemCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            FileParseCheckpointState nextState,
            String executionRef,
            Instant resolvedAt,
            Map<String, Object> safeSummary
    );
}
