package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;

import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseReviewRepository implements FileParseReviewRepository {

    private final FileParseReviewMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseReviewRepository(FileParseReviewMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(FileParseReviewSnapshot review) {
        mapper.insert(converter.toReviewEntity(review));
    }

    @Override
    public Optional<FileParseReviewSnapshot> findByCandidateItemId(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseReviewEntity>()
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", requireId(requestId, "requestId"))
                .eq("candidate_item_id", requireId(candidateItemId, "candidateItemId"))))
                .map(converter::toReviewSnapshot);
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }
}
