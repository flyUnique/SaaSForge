package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignFlow(
        Long id,
        String flowNo,
        Long tenantId,
        Long sourceAppId,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        String signedFileCode,
        EsignFlowStatus status,
        EsignSignMode signMode,
        String idempotencyKey,
        String providerFlowId,
        String providerFileId,
        Map<String, Object> lastCallbackPayload,
        Instant expiresAt,
        Instant completedAt,
        Instant rejectedAt,
        Instant cancelledAt,
        Instant archivedAt,
        String lastError,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public EsignFlow {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(signMode, "signMode must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(flowNo, "flowNo must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(sourceFileCode, "sourceFileCode must not be blank");
        requireText(idempotencyKey, "idempotencyKey must not be blank");
        lastCallbackPayload = JsonSnapshot.freezeMap(lastCallbackPayload, "lastCallbackPayload must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        validateStatusFields(status, signedFileCode, completedAt, rejectedAt, cancelledAt, archivedAt);
    }

    public static EsignFlow create(
            Long id,
            String flowNo,
            Long tenantId,
            Long sourceAppId,
            EsignProvider provider,
            String bizType,
            String bizId,
            String sourceFileCode,
            EsignSignMode signMode,
            Instant expiresAt,
            String idempotencyKey,
            Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignFlow(
                id, flowNo, tenantId, sourceAppId, provider, bizType, bizId, sourceFileCode, null,
                EsignFlowStatus.PREPARING, signMode, idempotencyKey, null, null, Map.of(), expiresAt, null, null, null, null, null,
                0L, now, now
        );
    }

    public EsignFlow markSignUrlReady(String providerFlowId, String providerFileId, Instant now) {
        requireStatus(EsignFlowStatus.PREPARING, "mark sign URL ready");
        requireText(providerFlowId, "providerFlowId must not be blank");
        requireText(providerFileId, "providerFileId must not be blank");
        return copy(EsignFlowStatus.SIGN_URL_READY, null, providerFlowId, providerFileId,
                lastCallbackPayload, null, null, null, null, null, now);
    }

    public EsignFlow markProviderFlowCreated(String providerFlowId, String providerFileId, Instant now) {
        requireStatus(EsignFlowStatus.PREPARING, "mark provider flow created");
        requireText(providerFlowId, "providerFlowId must not be blank");
        requireText(providerFileId, "providerFileId must not be blank");
        return copy(EsignFlowStatus.PREPARING, null, providerFlowId, providerFileId,
                lastCallbackPayload, null, null, null, null, null, now);
    }

    public EsignFlow markSigning(Instant now) {
        requireStatus(EsignFlowStatus.SIGN_URL_READY, "mark signing");
        return copy(EsignFlowStatus.SIGNING, null, providerFlowId, providerFileId,
                lastCallbackPayload, null, null, null, null, null, now);
    }

    public EsignFlow markCompletedPendingArchive(Map<String, Object> callbackPayload, Instant completedAt, Instant now) {
        requireReadyForTerminalState("mark completed pending archive");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        return copy(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE, null, providerFlowId, providerFileId,
                callbackPayload, completedAt, null, null, null, null, now);
    }

    public EsignFlow markCompleted(String signedFileCode, Instant archivedAt, Instant now) {
        requireStatus(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE, "mark completed");
        requireText(signedFileCode, "signedFileCode must not be blank");
        Objects.requireNonNull(archivedAt, "archivedAt must not be null");
        return copy(EsignFlowStatus.COMPLETED, signedFileCode, providerFlowId, providerFileId,
                lastCallbackPayload, completedAt, null, null, archivedAt, null, now);
    }

    public EsignFlow markRejected(Map<String, Object> callbackPayload, Instant rejectedAt, String reason, Instant now) {
        requireReadyForTerminalState("mark rejected");
        Objects.requireNonNull(rejectedAt, "rejectedAt must not be null");
        requireText(reason, "reason must not be blank");
        return copy(EsignFlowStatus.REJECTED, null, providerFlowId, providerFileId,
                callbackPayload, null, rejectedAt, null, null, reason, now);
    }

    public EsignFlow markExpired(Map<String, Object> callbackPayload, Instant now) {
        requireReadyForTerminalState("mark expired");
        return copy(EsignFlowStatus.EXPIRED, null, providerFlowId, providerFileId,
                callbackPayload, null, null, null, null, null, now);
    }

    public EsignFlow markCancelled(Map<String, Object> callbackPayload, Instant cancelledAt, Instant now) {
        requireReadyForTerminalState("mark cancelled");
        Objects.requireNonNull(cancelledAt, "cancelledAt must not be null");
        return copy(EsignFlowStatus.CANCELLED, null, providerFlowId, providerFileId,
                callbackPayload, null, null, cancelledAt, null, null, now);
    }

    public EsignFlow cancelBeforeProvider(Instant now) {
        requireStatus(EsignFlowStatus.PREPARING, "cancel before provider creation");
        if (providerFlowId != null || providerFileId != null) {
            throw new IllegalStateException("provider flow already exists");
        }
        return copy(EsignFlowStatus.CANCELLED, null, null, null,
                Map.of("cancelSource", "APPLICATION"), null, null, now, null, null, now);
    }

    public EsignFlow cancelAfterProvider(Instant now) {
        if (status != EsignFlowStatus.PREPARING
                && status != EsignFlowStatus.SIGN_URL_READY
                && status != EsignFlowStatus.SIGNING) {
            throw new IllegalStateException("cannot cancel flow in status " + status);
        }
        requireText(providerFlowId, "providerFlowId must not be blank");
        return copy(EsignFlowStatus.CANCELLED, null, providerFlowId, providerFileId,
                Map.of("cancelSource", "APPLICATION"), null, null, now, null, null, now);
    }

    public EsignFlow markFailed(String lastError, Instant now) {
        requireStatus(EsignFlowStatus.PREPARING, "mark failed");
        requireText(lastError, "lastError must not be blank");
        return copy(EsignFlowStatus.FAILED, null, providerFlowId, providerFileId,
                lastCallbackPayload, null, null, null, null, lastError, now);
    }

    private EsignFlow copy(
            EsignFlowStatus nextStatus,
            String nextSignedFileCode,
            String nextProviderFlowId,
            String nextProviderFileId,
            Map<String, Object> nextCallbackPayload,
            Instant nextCompletedAt,
            Instant nextRejectedAt,
            Instant nextCancelledAt,
            Instant nextArchivedAt,
            String nextLastError,
            Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignFlow(
                id, flowNo, tenantId, sourceAppId, provider, bizType, bizId, sourceFileCode, nextSignedFileCode,
                nextStatus, signMode, idempotencyKey, nextProviderFlowId, nextProviderFileId,
                nextCallbackPayload, expiresAt, nextCompletedAt, nextRejectedAt,
                nextCancelledAt, nextArchivedAt, nextLastError, versionNo, createdAt, now
        );
    }

    private void requireStatus(EsignFlowStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " flow in status " + status);
        }
    }

    private void requireReadyForTerminalState(String action) {
        if (status != EsignFlowStatus.SIGN_URL_READY && status != EsignFlowStatus.SIGNING) {
            throw new IllegalStateException("cannot " + action + " flow in status " + status);
        }
    }

    private static void validateStatusFields(
            EsignFlowStatus status,
            String signedFileCode,
            Instant completedAt,
            Instant rejectedAt,
            Instant cancelledAt,
            Instant archivedAt
    ) {
        if (status == EsignFlowStatus.COMPLETED) {
            requireText(signedFileCode, "signedFileCode must not be blank for a completed flow");
            Objects.requireNonNull(completedAt, "completedAt must not be null for a completed flow");
            Objects.requireNonNull(archivedAt, "archivedAt must not be null for a completed flow");
        }
        if (status == EsignFlowStatus.COMPLETED_PENDING_ARCHIVE) {
            Objects.requireNonNull(completedAt, "completedAt must not be null for a completed pending archive flow");
        }
        if (status == EsignFlowStatus.REJECTED) {
            Objects.requireNonNull(rejectedAt, "rejectedAt must not be null for a rejected flow");
        }
        if (status == EsignFlowStatus.CANCELLED) {
            Objects.requireNonNull(cancelledAt, "cancelledAt must not be null for a cancelled flow");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

}
