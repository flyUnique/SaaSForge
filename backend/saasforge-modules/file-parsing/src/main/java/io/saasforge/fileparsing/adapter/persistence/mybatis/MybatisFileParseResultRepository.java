package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseResultRepository implements FileParseResultRepository {

    private final FileParseResultMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseResultRepository(FileParseResultMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(FileParseResultSnapshot result) {
        mapper.insert(converter.toResultEntity(result));
    }

    @Override
    public Optional<FileParseResultSnapshot> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseResultEntity>()
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", requireId(requestId, "requestId"))))
                .map(converter::toResultSnapshot);
    }

    @Override
    public List<FileParseResultSnapshot> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        if (ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new QueryWrapper<FileParseResultEntity>()
                        .eq("tenant_id", requireId(tenantId, "tenantId"))
                        .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                        .in("request_id", ids))
                .stream()
                .map(converter::toResultSnapshot)
                .toList();
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }
}
