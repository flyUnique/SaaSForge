package io.saasforge.fileparsing.support;

import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import java.util.List;

public record RecordedArtifactRelations(List<FileParseArtifactRelationWrite> writes) implements FileParseArtifactRelationRepository {
    @Override public void save(FileParseArtifactRelation relation) { throw new UnsupportedOperationException(); }
    @Override public boolean exists(Long tenantId, Long appId, Long requestId, Long parentId, Long childId, FileParseArtifactRelationType type) {
        return writes.stream().anyMatch(value -> value.tenantId().equals(tenantId) && value.sourceAppId().equals(appId)
                && value.requestId().equals(requestId) && value.parentArtifactId().equals(parentId)
                && value.childArtifactId().equals(childId) && value.relationType() == type);
    }
}
