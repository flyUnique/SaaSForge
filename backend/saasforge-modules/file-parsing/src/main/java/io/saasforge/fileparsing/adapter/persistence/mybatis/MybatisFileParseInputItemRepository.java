package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisFileParseInputItemRepository implements FileParseInputItemRepository {

    private final FileParseInputItemMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseInputItemRepository(FileParseInputItemMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(FileParseInputItem item) {
        mapper.insert(converter.toInputItemEntity(item));
    }

    @Override
    public List<FileParseInputItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.selectList(scopedRequest(tenantId, sourceAppId, requestId).orderByAsc("item_order", "input_item_id"))
                .stream().map(converter::toInputItem).toList();
    }

    @Override
    public List<FileParseInputItem> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        if (ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new QueryWrapper<FileParseInputItemEntity>()
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .in("request_id", ids)
                        .orderByAsc("request_id", "item_order", "input_item_id"))
                .stream()
                .map(converter::toInputItem)
                .toList();
    }

    private static QueryWrapper<FileParseInputItemEntity> scopedRequest(Long tenantId, Long sourceAppId, Long requestId) {
        return new QueryWrapper<FileParseInputItemEntity>().eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"));
    }
}
