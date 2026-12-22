package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.List;

public interface FileParseArtifactRepository {

    void save(FileParseArtifact artifact);
    default java.util.Optional<FileParseArtifact> findById(Long tenantId,Long sourceAppId,Long requestId,Long artifactId) {
        throw new UnsupportedOperationException("exact owned artifact lookup unavailable");
    }

    /** Exact distinct metadata only; no request-wide materialization or truncation. */
    default List<FileParseArtifact> findByIds(Long tenantId,Long sourceAppId,Long requestId,List<Long> artifactIds) {
        throw new UnsupportedOperationException("exact scoped artifact batch unavailable");
    }

    default List<FileParseArtifact> findByRequestIdBounded(Long tenantId, Long sourceAppId, Long requestId, int maximum) {
        throw new UnsupportedOperationException("bounded source metadata unavailable");
    }

    List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    List<FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds);

    default boolean existsWithFileAndRole(Long tenantId, Long sourceAppId, Long requestId, String fileCode, FileParseArtifactRole role) {
        throw new UnsupportedOperationException("Exact scoped artifact lookup unavailable");
    }

    List<FileParseArtifact> findByRole(Long tenantId, Long sourceAppId, Long requestId, FileParseArtifactRole role);

    default List<FileParseArtifact> findExactOutput(Long tenantId, Long sourceAppId, Long requestId,
            String fileCode, FileParseArtifactRole role) {
        throw new UnsupportedOperationException("Exact scoped output lookup unavailable");
    }
}
