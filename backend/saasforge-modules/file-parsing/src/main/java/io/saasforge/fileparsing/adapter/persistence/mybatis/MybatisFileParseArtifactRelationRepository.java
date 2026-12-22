package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;

import java.util.Objects;

public final class MybatisFileParseArtifactRelationRepository implements FileParseArtifactRelationRepository {

    private final FileParseArtifactRelationMapper relationMapper;
    private final FileParseArtifactMapper artifactMapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseArtifactRelationRepository(
            FileParseArtifactRelationMapper relationMapper,
            FileParseArtifactMapper artifactMapper,
            FileParsingEntityConverter converter
    ) {
        this.relationMapper = Objects.requireNonNull(relationMapper, "relationMapper must not be null");
        this.artifactMapper = Objects.requireNonNull(artifactMapper, "artifactMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(FileParseArtifactRelation relation) {
        Objects.requireNonNull(relation, "relation must not be null");
        requireArtifactInRelationScope(relation, relation.parentArtifactId());
        requireArtifactInRelationScope(relation, relation.childArtifactId());
        relationMapper.insert(converter.toArtifactRelationEntity(relation));
    }

    @Override
    public boolean exists(Long tenantId, Long sourceAppId, Long requestId, Long parentId, Long childId,
            io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType type) {
        return relationMapper.selectCount(new QueryWrapper<FileParseArtifactRelationEntity>()
                .eq("tenant_id", tenantId).eq("source_app_id", sourceAppId).eq("request_id", requestId)
                .eq("parent_artifact_id", parentId).eq("child_artifact_id", childId).eq("relation_type", type.name())) > 0;
    }

    @Override
    public java.util.List<FileParseArtifactRelation> findByChild(Long tenantId, Long sourceAppId, Long requestId, Long childId) {
        return relationMapper.selectList(new QueryWrapper<FileParseArtifactRelationEntity>()
                .eq("tenant_id", Objects.requireNonNull(tenantId)).eq("source_app_id", Objects.requireNonNull(sourceAppId))
                .eq("request_id", Objects.requireNonNull(requestId)).eq("child_artifact_id", Objects.requireNonNull(childId))
                .orderByAsc("relation_order", "relation_id")).stream().map(row -> new FileParseArtifactRelation(row.relationId,
                        row.tenantId, row.sourceAppId, row.requestId, row.parentArtifactId, row.childArtifactId,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.valueOf(row.relationType),
                        row.relationOrder, row.createdByType, row.createdById, row.createdByRef, row.createdAt)).toList();
    }

    private void requireArtifactInRelationScope(FileParseArtifactRelation relation, Long artifactId) {
        FileParseArtifactEntity artifact = artifactMapper.selectOne(new QueryWrapper<FileParseArtifactEntity>()
                .eq("tenant_id", relation.tenantId()).eq("source_app_id", relation.sourceAppId())
                .eq("request_id", relation.requestId()).eq("artifact_id", artifactId));
        if (artifact == null || !relation.tenantId().equals(artifact.tenantId)
                || !relation.sourceAppId().equals(artifact.sourceAppId)
                || !relation.requestId().equals(artifact.requestId)
                || !artifactId.equals(artifact.artifactId)) {
            throw new IllegalArgumentException("artifact relation artifacts must belong to the same request scope");
        }
    }
}
