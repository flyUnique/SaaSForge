package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignCallbackRecordRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusEsignCallbackRecordRepository implements EsignCallbackRecordRepository {

    private final EsignCallbackRecordMapper mapper;
    private final EsignEntityConverter converter;

    public MybatisPlusEsignCallbackRecordRepository(EsignCallbackRecordMapper mapper, ObjectMapper objectMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = new EsignEntityConverter(Objects.requireNonNull(objectMapper, "objectMapper must not be null"));
    }

    @Override
    public Optional<EsignCallbackRecord> findByProviderEventId(EsignProvider provider, String providerEventId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(EsignCallbackRecordEntity.class)
                        .eq(EsignCallbackRecordEntity::getProvider,
                                Objects.requireNonNull(provider, "provider must not be null").name())
                        .eq(EsignCallbackRecordEntity::getProviderEventId,
                                requireText(providerEventId, "providerEventId"))))
                .map(converter::toDomain);
    }

    @Override
    public EsignCallbackRecord save(EsignCallbackRecord record) {
        Objects.requireNonNull(record, "record must not be null");
        EsignCallbackRecordEntity entity = converter.toEntity(record);
        if (mapper.selectOne(scope(record.tenantId(), record.id())) == null) {
            mapper.insert(entity);
            return record;
        }
        int updated = mapper.update(entity, scope(record.tenantId(), record.id())
                .eq(EsignCallbackRecordEntity::getVersionNo, record.versionNo()));
        if (updated != 1) {
            throw new IllegalStateException("esign callback record was modified concurrently");
        }
        return record;
    }

    @Override
    public boolean insertIfAbsent(EsignCallbackRecord record) {
        return mapper.insertIfAbsent(converter.toEntity(Objects.requireNonNull(record, "record must not be null"))) == 1;
    }

    private static LambdaQueryWrapper<EsignCallbackRecordEntity> scope(Long tenantId, Long recordId) {
        return Wrappers.lambdaQuery(EsignCallbackRecordEntity.class)
                .eq(EsignCallbackRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                .eq(EsignCallbackRecordEntity::getId, Objects.requireNonNull(recordId, "recordId must not be null"));
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
