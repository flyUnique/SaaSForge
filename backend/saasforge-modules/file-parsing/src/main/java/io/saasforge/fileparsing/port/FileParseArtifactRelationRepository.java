package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;

public interface FileParseArtifactRelationRepository {

    default boolean exists(Long tenantId, Long sourceAppId, Long requestId, Long parentId, Long childId,
            io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType type) {
        throw new UnsupportedOperationException("relation verification unavailable");
    }
    default java.util.List<FileParseArtifactRelation> findByChild(Long tenantId, Long sourceAppId, Long requestId, Long childId) {
        throw new UnsupportedOperationException("scoped relation closure unavailable");
    }
    void save(FileParseArtifactRelation relation);
}
