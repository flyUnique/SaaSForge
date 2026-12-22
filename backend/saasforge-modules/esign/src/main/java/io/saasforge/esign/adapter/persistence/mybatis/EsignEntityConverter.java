package io.saasforge.esign.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.domain.EsignCallbackProcessedResult;
import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class EsignEntityConverter {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST_TYPE = new TypeReference<>() {
    };
    private static final ObjectMapper SIGNING_OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final ObjectMapper objectMapper;

    public EsignEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public EsignFlowEntity toEntity(EsignFlow flow) {
        Objects.requireNonNull(flow, "flow must not be null");
        EsignFlowEntity entity = new EsignFlowEntity();
        entity.setId(flow.id());
        entity.setTenantId(flow.tenantId());
        entity.setSourceAppId(flow.sourceAppId());
        entity.setProvider(flow.provider().name());
        entity.setFlowNo(flow.flowNo());
        entity.setBizType(flow.bizType());
        entity.setBizId(flow.bizId());
        entity.setSourceFileCode(flow.sourceFileCode());
        entity.setSignedFileCode(flow.signedFileCode());
        entity.setStatus(flow.status().name());
        entity.setSignMode(flow.signMode().name());
        entity.setIdempotencyKey(flow.idempotencyKey());
        entity.setProviderFlowId(flow.providerFlowId());
        entity.setProviderFileId(flow.providerFileId());
        entity.setLastCallbackPayload(writeJson(flow.lastCallbackPayload()));
        entity.setExpiresAt(flow.expiresAt());
        entity.setCompletedAt(flow.completedAt());
        entity.setRejectedAt(flow.rejectedAt());
        entity.setCancelledAt(flow.cancelledAt());
        entity.setArchivedAt(flow.archivedAt());
        entity.setLastError(flow.lastError());
        entity.setVersionNo(flow.versionNo());
        entity.setCreatedAt(flow.createdAt());
        entity.setUpdatedAt(flow.updatedAt());
        return entity;
    }

    public EsignFlow toDomain(EsignFlowEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new EsignFlow(
                entity.getId(), entity.getFlowNo(), entity.getTenantId(), entity.getSourceAppId(),
                EsignProvider.valueOf(entity.getProvider()), entity.getBizType(), entity.getBizId(),
                entity.getSourceFileCode(), entity.getSignedFileCode(), EsignFlowStatus.valueOf(entity.getStatus()),
                EsignSignMode.valueOf(entity.getSignMode()), entity.getIdempotencyKey(), entity.getProviderFlowId(),
                entity.getProviderFileId(), readJson(entity.getLastCallbackPayload(), MAP_TYPE, Map.of()), entity.getExpiresAt(),
                entity.getCompletedAt(), entity.getRejectedAt(), entity.getCancelledAt(), entity.getArchivedAt(),
                entity.getLastError(), entity.getVersionNo(), entity.getCreatedAt(), entity.getUpdatedAt()
        );
    }

    public static EsignSignerEntity toSignerEntity(EsignSigner signer) {
        Objects.requireNonNull(signer, "signer must not be null");
        EsignSignerEntity entity = new EsignSignerEntity();
        entity.setId(signer.id());
        entity.setTenantId(signer.tenantId());
        entity.setSourceAppId(signer.sourceAppId());
        entity.setFlowId(signer.flowId());
        entity.setSignerKey(signer.signerKey());
        entity.setSignerType(signer.signerType().name());
        entity.setSignerRole(signer.signerRole());
        entity.setSignerName(signer.name());
        entity.setMobile(signer.mobile());
        entity.setEmail(signer.email());
        entity.setOrganizationName(signer.organizationName());
        entity.setOrganizationCertNo(signer.organizationCertNo());
        entity.setLegalRepresentativeName(signer.legalRepresentativeName());
        entity.setOperatorName(signer.operatorName());
        entity.setOperatorMobile(signer.operatorMobile());
        entity.setRefType(signer.refType());
        entity.setRefId(signer.refId());
        entity.setSignOrder(signer.signOrder());
        entity.setRequired(signer.required());
        entity.setStatus(signer.status().name());
        writeRef(signer.accountSubjectRef(), entity::setAccountRefType, entity::setAccountRefId);
        writeRef(
                signer.organizationSubjectRef(),
                entity::setOrganizationRefType,
                entity::setOrganizationRefId
        );
        writeRef(signer.sealSubjectRef(), entity::setSealRefType, entity::setSealRefId);
        entity.setProviderSignerId(signer.providerSignerId());
        entity.setProviderAccountId(signer.providerAccountId());
        entity.setProviderOrganizationId(signer.providerOrganizationId());
        entity.setProviderSealId(signer.providerSealId());
        entity.setSignUrl(signer.signUrl());
        entity.setSignUrlExpiresAt(signer.signUrlExpiresAt());
        entity.setProviderSmsNoticeStatus(enumName(signer.providerSmsNoticeStatus()));
        entity.setProviderSmsNoticeUpdatedAt(signer.providerSmsNoticeUpdatedAt());
        entity.setProviderSmsNoticeFailureReason(signer.providerSmsNoticeFailureReason());
        entity.setSignedAt(signer.signedAt());
        entity.setRejectedAt(signer.rejectedAt());
        entity.setRejectReason(signer.rejectReason());
        entity.setLastCallbackPayload(writeSigningJson(signer.lastCallbackPayload()));
        entity.setVersionNo(signer.versionNo());
        entity.setCreatedAt(signer.createdAt());
        entity.setUpdatedAt(signer.updatedAt());
        return entity;
    }

    public static EsignSigner toSigner(EsignSignerEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new EsignSigner(
                entity.getId(), entity.getTenantId(), entity.getSourceAppId(), entity.getFlowId(), entity.getSignerKey(),
                EsignSignerType.valueOf(entity.getSignerType()), entity.getSignerRole(), entity.getSignerName(),
                entity.getMobile(), entity.getEmail(), entity.getOrganizationName(), entity.getOrganizationCertNo(),
                entity.getLegalRepresentativeName(), entity.getOperatorName(), entity.getOperatorMobile(), entity.getRefType(),
                entity.getRefId(), entity.getSignOrder(), entity.isRequired(), EsignSignerStatus.valueOf(entity.getStatus()),
                readRef(entity.getAccountRefType(), entity.getAccountRefId()),
                readRef(entity.getOrganizationRefType(), entity.getOrganizationRefId()),
                readRef(entity.getSealRefType(), entity.getSealRefId()),
                entity.getProviderSignerId(), entity.getProviderAccountId(), entity.getProviderOrganizationId(),
                entity.getProviderSealId(), entity.getSignUrl(), entity.getSignUrlExpiresAt(),
                enumValue(EsignProviderSmsNoticeStatus.class, entity.getProviderSmsNoticeStatus()),
                entity.getProviderSmsNoticeUpdatedAt(), entity.getProviderSmsNoticeFailureReason(), entity.getSignedAt(),
                entity.getRejectedAt(), entity.getRejectReason(), readSigningJson(entity.getLastCallbackPayload()),
                entity.getVersionNo(), entity.getCreatedAt(), entity.getUpdatedAt()
        );
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> enumType, String value) {
        return value == null || value.isBlank() ? null : Enum.valueOf(enumType, value);
    }

    public static EsignSignFieldEntity toSignFieldEntity(EsignSignField field) {
        Objects.requireNonNull(field, "field must not be null");
        EsignSignFieldEntity entity = new EsignSignFieldEntity();
        entity.setId(field.id());
        entity.setTenantId(field.tenantId());
        entity.setSourceAppId(field.sourceAppId());
        entity.setFlowId(field.flowId());
        entity.setSignerId(field.signerId());
        entity.setFieldKey(field.fieldKey());
        entity.setAction(field.action().name());
        entity.setPositionType(field.positionType().name());
        entity.setPageNo(field.pageNo());
        entity.setX(decimal(field.x()));
        entity.setY(decimal(field.y()));
        entity.setWidth(decimal(field.width()));
        entity.setHeight(decimal(field.height()));
        entity.setKeyword(field.keyword());
        entity.setKeywordOffsetX(decimal(field.keywordOffsetX()));
        entity.setKeywordOffsetY(decimal(field.keywordOffsetY()));
        entity.setKeywordOccurrence(field.keywordOccurrence());
        entity.setProviderFieldId(field.providerFieldId());
        entity.setVersionNo(field.versionNo());
        entity.setCreatedAt(field.createdAt());
        entity.setUpdatedAt(field.updatedAt());
        return entity;
    }

    public static EsignSignField toSignField(EsignSignFieldEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new EsignSignField(
                entity.getId(), entity.getTenantId(), entity.getSourceAppId(), entity.getFlowId(), entity.getSignerId(),
                entity.getFieldKey(), EsignSignAction.valueOf(entity.getAction()),
                EsignSignFieldPositionType.valueOf(entity.getPositionType()), entity.getPageNo(), text(entity.getX()),
                text(entity.getY()), text(entity.getWidth()), text(entity.getHeight()), entity.getKeyword(),
                text(entity.getKeywordOffsetX()), text(entity.getKeywordOffsetY()),
                keywordOccurrence(entity),
                entity.getProviderFieldId(),
                entity.getVersionNo(), entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private static Integer keywordOccurrence(EsignSignFieldEntity entity) {
        if (EsignSignFieldPositionType.KEYWORD.name().equals(entity.getPositionType())
                && entity.getKeywordOccurrence() == null) {
            return 1;
        }
        return entity.getKeywordOccurrence();
    }

    private static BigDecimal decimal(String value) {
        return value == null || value.isBlank() ? null : new BigDecimal(value);
    }

    private static void writeRef(
            EsignSubjectRef ref,
            java.util.function.Consumer<String> typeConsumer,
            java.util.function.Consumer<String> idConsumer
    ) {
        if (ref != null) {
            typeConsumer.accept(ref.type().name());
            idConsumer.accept(ref.id());
        }
    }

    private static EsignSubjectRef readRef(String type, String id) {
        if (type == null && id == null) {
            return null;
        }
        if (type == null || id == null) {
            throw new IllegalStateException("esign signer logical reference must contain both type and id");
        }
        return new EsignSubjectRef(EsignSubjectRefType.valueOf(type), id);
    }

    private static String text(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    public EsignCallbackRecordEntity toEntity(EsignCallbackRecord record) {
        Objects.requireNonNull(record, "record must not be null");
        EsignCallbackRecordEntity entity = new EsignCallbackRecordEntity();
        entity.setId(record.id());
        entity.setTenantId(record.tenantId());
        entity.setProvider(record.provider().name());
        entity.setProviderEventId(record.providerEventId());
        entity.setEventType(record.eventType());
        entity.setProviderFlowId(record.providerFlowId());
        entity.setFlowId(record.flowId());
        entity.setPayloadDigest(record.payloadDigest());
        entity.setPayloadSnapshot(writeJson(record.payloadSnapshot()));
        entity.setProcessedResult(record.processedResult().name());
        entity.setReceivedAt(record.receivedAt());
        entity.setProcessedAt(record.processedAt());
        entity.setLastError(record.lastError());
        entity.setVersionNo(record.versionNo());
        entity.setCreatedAt(record.createdAt());
        entity.setUpdatedAt(record.updatedAt());
        return entity;
    }

    public EsignCallbackRecord toDomain(EsignCallbackRecordEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new EsignCallbackRecord(
                entity.getId(), entity.getTenantId(), EsignProvider.valueOf(entity.getProvider()),
                entity.getProviderEventId(), entity.getEventType(), entity.getProviderFlowId(), entity.getFlowId(),
                entity.getPayloadDigest(), readJson(entity.getPayloadSnapshot(), MAP_TYPE, Map.of()),
                EsignCallbackProcessedResult.valueOf(entity.getProcessedResult()), entity.getReceivedAt(),
                entity.getProcessedAt(), entity.getLastError(), entity.getVersionNo(), entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize esign JSON snapshot", ex);
        }
    }

    private <T> T readJson(String value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return objectMapper.readValue(value, typeReference);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to deserialize esign JSON snapshot", ex);
        }
    }

    private static String writeSigningJson(Map<String, Object> value) {
        try {
            return SIGNING_OBJECT_MAPPER.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize esign signer callback payload", ex);
        }
    }

    private static Map<String, Object> readSigningJson(String value) {
        if (value == null || value.isBlank()) {
            return Map.of();
        }
        try {
            return SIGNING_OBJECT_MAPPER.readValue(value, MAP_TYPE);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to deserialize esign signer callback payload", ex);
        }
    }
}
