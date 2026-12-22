package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class MybatisFileParseGroupRepository implements FileParseGroupRepository {

    private final FileParseGroupMapper groupMapper;
    private final FileParseGroupItemMapper groupItemMapper;
    private final FileParseArtifactMapper artifactMapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseGroupRepository(
            FileParseGroupMapper groupMapper,
            FileParseGroupItemMapper groupItemMapper,
            FileParseArtifactMapper artifactMapper,
            FileParsingEntityConverter converter
    ) {
        this.groupMapper = Objects.requireNonNull(groupMapper, "groupMapper must not be null");
        this.groupItemMapper = Objects.requireNonNull(groupItemMapper, "groupItemMapper must not be null");
        this.artifactMapper = Objects.requireNonNull(artifactMapper, "artifactMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<FileParseGroup> findById(Long tenantId,Long sourceAppId,Long requestId,Long groupId) {
        return Optional.ofNullable(groupMapper.selectOne(scopedRequest(tenantId,sourceAppId,requestId).eq("group_id",groupId))).map(converter::toGroup);
    }
    @Override
    public List<FileParseGroupItem> findItemsByGroup(Long tenantId,Long sourceAppId,Long requestId,Long groupId,int maximum) {
        if (maximum<1 || maximum>20_001) throw new IllegalArgumentException("group metadata limit invalid");
        return groupItemMapper.selectList(new QueryWrapper<FileParseGroupItemEntity>().eq("tenant_id",tenantId).eq("source_app_id",sourceAppId)
                .eq("request_id",requestId).eq("group_id",groupId).orderByAsc("item_order","group_item_id").last("LIMIT "+maximum))
                .stream().map(converter::toGroupItem).toList();
    }

    @Override
    public boolean containsPage(Long tenantId, Long sourceAppId, Long requestId, Long groupId, Long artifactId) {
        return groupItemMapper.exists(new QueryWrapper<FileParseGroupItemEntity>()
                .eq("tenant_id", tenantId).eq("source_app_id", sourceAppId).eq("request_id", requestId)
                .eq("group_id", groupId).eq("artifact_id", artifactId).eq("role_in_group", FileParseGroupItemRole.PAGE.name()));
    }

    @Override
    public void save(FileParseGroup group) {
        groupMapper.insert(converter.toGroupEntity(group));
    }

    @Override
    public List<FileParseGroup> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return groupMapper.selectList(scopedRequest(tenantId, sourceAppId, requestId).orderByAsc("group_order", "group_id"))
                .stream().map(converter::toGroup).toList();
    }

    @Override
    public List<FileParseGroup> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        Long tenant = FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId");
        Long app = FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId");
        List<Long> ids = FileParseWorkspaceRepositorySupport.requireRequestIds(requestIds);
        if (ids.isEmpty()) return List.of();
        return groupMapper.selectList(new QueryWrapper<FileParseGroupEntity>()
                        .eq("tenant_id", tenant).eq("source_app_id", app).in("request_id", ids)
                        .orderByAsc("request_id", "group_order", "group_id"))
                .stream().map(converter::toGroup).toList();
    }

    @Override
    public Optional<FileParseGroup> findByGroupCode(Long tenantId, Long sourceAppId, Long requestId, String groupCode) {
        String requiredGroupCode = requireText(groupCode, "groupCode");
        return Optional.ofNullable(groupMapper.selectOne(scopedRequest(tenantId, sourceAppId, requestId)
                        .eq("group_code", requiredGroupCode)))
                .map(converter::toGroup);
    }

    @Override
    public List<FileParseGroupItem> findItemsByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return groupItemMapper.selectList(new QueryWrapper<FileParseGroupItemEntity>()
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                        .orderByAsc("group_id", "item_order", "group_item_id"))
                .stream()
                .map(converter::toGroupItem)
                .toList();
    }

    @Override
    public boolean compareAndUpdate(FileParseGroup group, long expectedVersionNo) {
        FileParseGroup requiredGroup = Objects.requireNonNull(group, "group must not be null");
        if (expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        FileParseGroupEntity entity = converter.toGroupEntity(requiredGroup);
        return groupMapper.compareAndUpdate(entity, expectedVersionNo) == 1;
    }

    @Override
    @Transactional
    public void replaceGroupItems(Long tenantId, Long sourceAppId, Long requestId, Long groupId, List<FileParseGroupItem> items) {
        Long requiredTenantId = FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId");
        Long requiredSourceAppId = FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId");
        Long requiredRequestId = FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId");
        Long requiredGroupId = FileParseWorkspaceRepositorySupport.requireId(groupId, "groupId");
        List<FileParseGroupItem> requiredItems = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        requireGroupInScope(requiredTenantId, requiredSourceAppId, requiredRequestId, requiredGroupId);
        for (FileParseGroupItem item : requiredItems) {
            if (!requiredTenantId.equals(item.tenantId()) || !requiredSourceAppId.equals(item.sourceAppId())
                    || !requiredRequestId.equals(item.requestId()) || !requiredGroupId.equals(item.groupId())) {
                throw new IllegalArgumentException("group items must belong to the replacement request and group scope");
            }
            requireArtifactInScope(requiredTenantId, requiredSourceAppId, requiredRequestId, item.artifactId());
        }
        groupItemMapper.delete(new QueryWrapper<FileParseGroupItemEntity>().eq("tenant_id", requiredTenantId)
                .eq("source_app_id", requiredSourceAppId).eq("request_id", requiredRequestId).eq("group_id", requiredGroupId));
        requiredItems.forEach(item -> groupItemMapper.insert(converter.toGroupItemEntity(item)));
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static QueryWrapper<FileParseGroupEntity> scopedRequest(Long tenantId, Long sourceAppId, Long requestId) {
        return new QueryWrapper<FileParseGroupEntity>().eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"));
    }

    private void requireGroupInScope(Long tenantId, Long sourceAppId, Long requestId, Long groupId) {
        FileParseGroupEntity group = groupMapper.selectOne(new QueryWrapper<FileParseGroupEntity>()
                .eq("tenant_id", tenantId).eq("source_app_id", sourceAppId)
                .eq("request_id", requestId).eq("group_id", groupId));
        if (group == null || !tenantId.equals(group.tenantId) || !sourceAppId.equals(group.sourceAppId)
                || !requestId.equals(group.requestId) || !groupId.equals(group.groupId)) {
            throw new IllegalArgumentException("group must belong to the replacement request scope");
        }
    }

    private void requireArtifactInScope(Long tenantId, Long sourceAppId, Long requestId, Long artifactId) {
        FileParseArtifactEntity artifact = artifactMapper.selectOne(new QueryWrapper<FileParseArtifactEntity>()
                .eq("tenant_id", tenantId).eq("source_app_id", sourceAppId)
                .eq("request_id", requestId).eq("artifact_id", artifactId));
        if (artifact == null || !tenantId.equals(artifact.tenantId) || !sourceAppId.equals(artifact.sourceAppId)
                || !requestId.equals(artifact.requestId) || !artifactId.equals(artifact.artifactId)) {
            throw new IllegalArgumentException("group item artifact must belong to the replacement request scope");
        }
    }
}
