package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Objects;

public record EsignSignField(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        Long signerId,
        String fieldKey,
        EsignSignAction action,
        EsignSignFieldPositionType positionType,
        Integer pageNo,
        String x,
        String y,
        String width,
        String height,
        String keyword,
        String keywordOffsetX,
        String keywordOffsetY,
        Integer keywordOccurrence,
        String providerFieldId,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public EsignSignField {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(flowId, "flowId must not be null");
        Objects.requireNonNull(signerId, "signerId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(positionType, "positionType must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(fieldKey, "fieldKey must not be blank");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (positionType == EsignSignFieldPositionType.COORDINATE) {
            Objects.requireNonNull(pageNo, "pageNo must not be null");
            requireText(x, "x must not be blank");
            requireText(y, "y must not be blank");
            requireText(width, "width must not be blank");
            requireText(height, "height must not be blank");
            if (keywordOccurrence != null) {
                throw new IllegalArgumentException("keywordOccurrence must be null for coordinate position");
            }
        } else {
            requireText(keyword, "keyword must not be blank");
            requireText(width, "width must not be blank");
            requireText(height, "height must not be blank");
            if (keywordOccurrence == null || keywordOccurrence < 1) {
                throw new IllegalArgumentException("keywordOccurrence must be positive for keyword position");
            }
        }
    }

    public static EsignSignField create(
            Long id, Long tenantId, Long sourceAppId, Long flowId, Long signerId, String fieldKey,
            EsignSignAction action, EsignSignFieldPositionType positionType, Integer pageNo, String x, String y,
            String width, String height, String keyword, String keywordOffsetX, String keywordOffsetY,
            Integer keywordOccurrence, Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignSignField(
                id, tenantId, sourceAppId, flowId, signerId, fieldKey, action, positionType, pageNo, x, y, width,
                height, keyword, keywordOffsetX, keywordOffsetY, keywordOccurrence, null, 0L, now, now
        );
    }

    public EsignSignField(
            Long id, Long tenantId, Long sourceAppId, Long flowId, Long signerId, String fieldKey,
            EsignSignAction action, EsignSignFieldPositionType positionType, Integer pageNo, String x, String y,
            String width, String height, String keyword, String keywordOffsetX, String keywordOffsetY,
            String providerFieldId, Long versionNo, Instant createdAt, Instant updatedAt
    ) {
        this(id, tenantId, sourceAppId, flowId, signerId, fieldKey, action, positionType, pageNo, x, y, width,
                height, keyword, keywordOffsetX, keywordOffsetY, null, providerFieldId, versionNo, createdAt, updatedAt);
    }

    public static EsignSignField create(
            Long id, Long tenantId, Long sourceAppId, Long flowId, Long signerId, String fieldKey,
            EsignSignAction action, EsignSignFieldPositionType positionType, Integer pageNo, String x, String y,
            String width, String height, String keyword, String keywordOffsetX, String keywordOffsetY, Instant now
    ) {
        return create(id, tenantId, sourceAppId, flowId, signerId, fieldKey, action, positionType, pageNo, x, y,
                width, height, keyword, keywordOffsetX, keywordOffsetY, null, now);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
