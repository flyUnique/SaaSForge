package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisFileParseArtifactRepository implements FileParseArtifactRepository {

    private final FileParseArtifactMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseArtifactRepository(FileParseArtifactMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public List<FileParseArtifact> findByRequestIdBounded(Long tenantId, Long sourceAppId, Long requestId, int maximum) {
        if (maximum<1 || maximum>20_001) throw new IllegalArgumentException("source metadata limit invalid");
        return mapper.selectList(scopedRequest(tenantId,sourceAppId,requestId).orderByAsc("artifact_id").last("LIMIT "+maximum))
                .stream().map(converter::toArtifact).toList();
    }

    @Override
    public void save(FileParseArtifact artifact) {
        mapper.insert(converter.toArtifactEntity(artifact));
    }
    @Override public java.util.Optional<FileParseArtifact> findById(Long tenantId,Long sourceAppId,Long requestId,Long artifactId) {
        var row=mapper.selectOne(scopedRequest(tenantId,sourceAppId,requestId).eq("artifact_id",FileParseWorkspaceRepositorySupport.requireId(artifactId,"artifactId")));
        return java.util.Optional.ofNullable(row).map(converter::toArtifact);
    }

    @Override public List<FileParseArtifact> findByIds(Long tenantId,Long sourceAppId,Long requestId,List<Long> artifactIds) {
        var query=scopedRequest(tenantId,sourceAppId,requestId);var ids=List.copyOf(Objects.requireNonNull(artifactIds));
        if(ids.size()>10000 || ids.stream().distinct().count()!=ids.size())throw new IllegalArgumentException("artifact metadata batch must contain at most 10000 distinct IDs");
        ids.forEach(id->FileParseWorkspaceRepositorySupport.requireId(id,"artifactId"));if(ids.isEmpty())return List.of();
        return mapper.selectList(query.in("artifact_id",ids).orderByAsc("artifact_id")).stream().map(converter::toArtifact).toList();
    }

    @Override
    public List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.selectList(scopedRequest(tenantId, sourceAppId, requestId).orderByAsc("artifact_id"))
                .stream().map(converter::toArtifact).toList();
    }

    @Override
    public List<FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        if (ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new QueryWrapper<FileParseArtifactEntity>()
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .in("request_id", ids)
                        .orderByAsc("request_id", "artifact_id"))
                .stream()
                .map(converter::toArtifact)
                .toList();
    }

    @Override
    public boolean existsWithFileAndRole(Long tenantId, Long sourceAppId, Long requestId, String fileCode, FileParseArtifactRole role) {
        return mapper.exists(scopedRequest(tenantId, sourceAppId, requestId)
                .eq("artifact_role", Objects.requireNonNull(role).name())
                .eq("file_code", Objects.requireNonNull(fileCode)));
    }

    @Override
    public List<FileParseArtifact> findByRole(Long tenantId, Long sourceAppId, Long requestId, FileParseArtifactRole role) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        return mapper.selectList(scopedRequest(tenantId, sourceAppId, requestId).eq("artifact_role", role.name()).orderByAsc("artifact_id"))
                .stream().map(converter::toArtifact).toList();
    }

    @Override
    public List<FileParseArtifact> findExactOutput(Long tenantId, Long sourceAppId, Long requestId,
            String fileCode, FileParseArtifactRole role) {
        return mapper.selectList(scopedRequest(tenantId, sourceAppId, requestId).eq("artifact_role", role.name())
                .eq("file_code", fileCode).last("LIMIT 2")).stream().map(converter::toArtifact).toList();
    }

    private static QueryWrapper<FileParseArtifactEntity> scopedRequest(Long tenantId, Long sourceAppId, Long requestId) {
        return new QueryWrapper<FileParseArtifactEntity>().eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"));
    }
}
