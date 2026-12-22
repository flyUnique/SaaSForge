package io.saasforge.ocr.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrUrlSourceSnapshot;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;
import java.util.Objects;

public class MybatisPlusOcrRecognitionRepository implements OcrRecognitionRepository {
    private static final JsonMapper JSON = new JsonMapper();

    private final OcrRecognitionMapper mapper;

    public MybatisPlusOcrRecognitionRepository(
            OcrRecognitionMapper mapper
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");

    }

    @Override
    public void lockSubmission(Long tenantId, Long sourceAppId, String idempotencyKey) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new IllegalArgumentException("idempotencyKey is required");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("OCR submission locking requires a transaction");
        }
        mapper.lockSubmission(tenantId, sourceAppId, idempotencyKey);
    }

    @Override public void save(OcrRecognition value) {
        OcrRecognitionEntity entity = entity(value);
        OcrRecognitionEntity existing = one(OcrRecognitionEntity::getId, value.id(), value.tenantId(), value.sourceAppId());
        if (existing == null) {
            mapper.insert(entity);
        } else {
            if (!sameProfile(existing.executionProfilePayload, value.executionProfilePayload())) {
                throw new IllegalStateException("OCR accepted execution profile cannot change");
            }
            int changed = mapper.update(entity, Wrappers.lambdaQuery(OcrRecognitionEntity.class)
                    .eq(OcrRecognitionEntity::getId, value.id()).eq(OcrRecognitionEntity::getTenantId, value.tenantId())
                    .eq(OcrRecognitionEntity::getSourceAppId, value.sourceAppId()));
            if (changed != 1) throw new IllegalStateException("OCR recognition update did not persist");
        }
    }
    private static boolean sameProfile(String accepted, String proposed) {
        if (Objects.equals(accepted, proposed)) return true;
        if (accepted == null || proposed == null) return false;
        try {
            return io.saasforge.common.json.JsonContractSupport.canonicalJson(JSON.readTree(accepted)).equals(
                    io.saasforge.common.json.JsonContractSupport.canonicalJson(JSON.readTree(proposed)));
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("OCR accepted execution profile is invalid");
        }
    }

    @Override public Optional<OcrRecognition> findById(Long tenantId, Long sourceAppId, Long id) { return find(one(OcrRecognitionEntity::getId, id, tenantId, sourceAppId)); }
    @Override public Optional<OcrRecognition> findByIdempotencyKey(Long tenantId, Long sourceAppId, String key) { return find(one(OcrRecognitionEntity::getIdempotencyKey, key, tenantId, sourceAppId)); }
    @Override public Optional<OcrRecognition> findByAsyncJobId(Long tenantId, Long sourceAppId, Long jobId) { return find(one(OcrRecognitionEntity::getAsyncJobId, jobId, tenantId, sourceAppId)); }

    private <T> OcrRecognitionEntity one(com.baomidou.mybatisplus.core.toolkit.support.SFunction<OcrRecognitionEntity, T> column, T value, Long tenantId, Long sourceAppId) {
        LambdaQueryWrapper<OcrRecognitionEntity> query = Wrappers.lambdaQuery(OcrRecognitionEntity.class).eq(OcrRecognitionEntity::getTenantId, tenantId).eq(OcrRecognitionEntity::getSourceAppId, sourceAppId).eq(column, value);
        return mapper.selectOne(query);
    }
    private Optional<OcrRecognition> find(OcrRecognitionEntity entity) { return Optional.ofNullable(entity).map(this::domain); }
    private OcrRecognition domain(OcrRecognitionEntity entity) {
        OcrUrlSourceSnapshot source = urlSource(entity);
        return new OcrRecognition(entity.id, entity.tenantId, entity.sourceAppId, entity.asyncJobId, entity.fileCode,
                OcrRecognitionType.valueOf(entity.recognitionType), entity.providerCode, entity.idempotencyKey,
                entity.resultPayload, entity.resultSummaryPayload, entity.providerRequestId, entity.providerErrorCode,
                entity.createdAt, entity.completedAt, entity.updatedAt, entity.versionNo, source, entity.executionProfilePayload);
    }

    private OcrUrlSourceSnapshot urlSource(OcrRecognitionEntity entity) {
        if ("FILE".equals(entity.sourceType) && entity.sourceDigest == null && entity.sourcePayload == null) {
            return null;
        }
        if (!"URL".equals(entity.sourceType) || entity.sourcePayload == null || entity.sourceDigest == null) {
            throw new IllegalStateException("OCR persisted source is invalid");
        }
        try {
            OcrUrlSourceSnapshot source = JSON.readValue(entity.sourcePayload, OcrUrlSourceSnapshot.class);
            if (source == null || !entity.sourceDigest.equals(source.digest())) {
                throw new IllegalStateException("OCR persisted source is invalid");
            }
            return source;
        } catch (JacksonException failure) {
            throw new IllegalStateException("OCR persisted source is invalid");
        }
    }

    private OcrRecognitionEntity entity(OcrRecognition value) {
        OcrRecognitionEntity entity = new OcrRecognitionEntity();
        entity.id = value.id();
        entity.tenantId = value.tenantId();
        entity.sourceAppId = value.sourceAppId();
        entity.asyncJobId = value.asyncJobId();
        entity.fileCode = value.fileCode();
        entity.sourceType = value.sourceType();
        if (value.urlSource() != null) {
            entity.sourceDigest = value.urlSource().digest();
            try {
                entity.sourcePayload = JSON.writeValueAsString(value.urlSource());
            } catch (JacksonException failure) {
                throw new IllegalStateException("OCR source could not be persisted");
            }
        }
        entity.recognitionType = value.recognitionType().name();
        entity.providerCode = value.providerCode();
        entity.idempotencyKey = value.idempotencyKey();
        entity.executionProfilePayload = value.executionProfilePayload();
        entity.resultPayload = value.resultPayload();
        entity.resultSummaryPayload = value.resultSummaryPayload();
        entity.providerRequestId = value.providerRequestId();
        entity.providerErrorCode = value.providerErrorCode();
        entity.createdAt = value.createdAt();
        entity.completedAt = value.completedAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        return entity;
    }
}
