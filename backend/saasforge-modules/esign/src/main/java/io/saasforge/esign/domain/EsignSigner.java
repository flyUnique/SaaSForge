package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record EsignSigner(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long flowId,
        String signerKey,
        EsignSignerType signerType,
        String signerRole,
        String name,
        String mobile,
        String email,
        String organizationName,
        String organizationCertNo,
        String legalRepresentativeName,
        String operatorName,
        String operatorMobile,
        String refType,
        String refId,
        Integer signOrder,
        boolean required,
        EsignSignerStatus status,
        EsignSubjectRef accountSubjectRef,
        EsignSubjectRef organizationSubjectRef,
        EsignSubjectRef sealSubjectRef,
        String providerSignerId,
        String providerAccountId,
        String providerOrganizationId,
        String providerSealId,
        String signUrl,
        Instant signUrlExpiresAt,
        EsignProviderSmsNoticeStatus providerSmsNoticeStatus,
        Instant providerSmsNoticeUpdatedAt,
        String providerSmsNoticeFailureReason,
        Instant signedAt,
        Instant rejectedAt,
        String rejectReason,
        Map<String, Object> lastCallbackPayload,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public EsignSigner {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(flowId, "flowId must not be null");
        Objects.requireNonNull(signerType, "signerType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(signerKey, "signerKey must not be blank");
        requireText(signerRole, "signerRole must not be blank");
        requireText(refType, "refType must not be blank");
        requireText(refId, "refId must not be blank");
        if (signOrder == null || signOrder <= 0) {
            throw new IllegalArgumentException("signOrder must be positive");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        requireRefType(accountSubjectRef, EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "accountSubjectRef");
        requireRefType(
                organizationSubjectRef,
                EsignSubjectRefType.CONTRACT_SIGNING_ENTITY,
                "organizationSubjectRef"
        );
        requireRefType(sealSubjectRef, EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "sealSubjectRef");
        lastCallbackPayload = JsonSnapshot.freezeMap(lastCallbackPayload, "lastCallbackPayload must not be null");
    }

    public EsignSigner(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long flowId,
            String signerKey,
            EsignSignerType signerType,
            String signerRole,
            String name,
            String mobile,
            String email,
            String organizationName,
            String organizationCertNo,
            String legalRepresentativeName,
            String operatorName,
            String operatorMobile,
            String refType,
            String refId,
            Integer signOrder,
            boolean required,
            EsignSignerStatus status,
            String providerSignerId,
            String providerAccountId,
            String providerOrganizationId,
            String providerSealId,
            String signUrl,
            Instant signUrlExpiresAt,
            Instant signedAt,
            Instant rejectedAt,
            String rejectReason,
            Map<String, Object> lastCallbackPayload,
            Long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(
                id, tenantId, sourceAppId, flowId, signerKey, signerType, signerRole, name, mobile, email,
                organizationName, organizationCertNo, legalRepresentativeName, operatorName, operatorMobile, refType,
                refId, signOrder, required, status, null, null, null, providerSignerId, providerAccountId,
                providerOrganizationId, providerSealId, signUrl, signUrlExpiresAt, null, null, null, signedAt,
                rejectedAt, rejectReason, lastCallbackPayload, versionNo, createdAt, updatedAt
        );
    }

    public static EsignSigner create(
            Long id, Long tenantId, Long sourceAppId, Long flowId, String signerKey, EsignSignerType signerType,
            String signerRole, String name, String mobile, String email, String organizationName,
            String organizationCertNo, String legalRepresentativeName, String operatorName, String operatorMobile,
            String refType, String refId, Integer signOrder, boolean required, EsignSubjectRef accountSubjectRef,
            EsignSubjectRef organizationSubjectRef, EsignSubjectRef sealSubjectRef, String providerAccountId,
            String providerOrganizationId, String providerSealId, Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignSigner(
                id, tenantId, sourceAppId, flowId, signerKey, signerType, signerRole, name, mobile, email,
                organizationName, organizationCertNo, legalRepresentativeName, operatorName, operatorMobile, refType,
                refId, signOrder, required, EsignSignerStatus.PENDING, accountSubjectRef, organizationSubjectRef,
                sealSubjectRef, null, providerAccountId,
                providerOrganizationId, providerSealId, null, null, null, null, null, null, null, null, Map.of(),
                0L, now, now
        );
    }

    public static EsignSigner create(
            Long id, Long tenantId, Long sourceAppId, Long flowId, String signerKey, EsignSignerType signerType,
            String signerRole, String name, String mobile, String email, String organizationName,
            String organizationCertNo, String legalRepresentativeName, String operatorName, String operatorMobile,
            String refType, String refId, Integer signOrder, boolean required, String providerAccountId,
            String providerOrganizationId, String providerSealId, Instant now
    ) {
        return create(
                id, tenantId, sourceAppId, flowId, signerKey, signerType, signerRole, name, mobile, email,
                organizationName, organizationCertNo, legalRepresentativeName, operatorName, operatorMobile,
                refType, refId, signOrder, required, null, null, null, providerAccountId,
                providerOrganizationId, providerSealId, now
        );
    }

    public EsignSigner markSignUrlReady(
            String providerSignerId, String providerAccountId, String providerOrganizationId, String signUrl,
            Instant signUrlExpiresAt, Instant now
    ) {
        requireStatus(EsignSignerStatus.PENDING, "mark sign URL ready");
        requireText(signUrl, "signUrl must not be blank");
        Objects.requireNonNull(signUrlExpiresAt, "signUrlExpiresAt must not be null");
        return copy(EsignSignerStatus.SIGN_URL_READY, providerSignerId, providerAccountId, providerOrganizationId,
                signUrl, signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, null, null, null, lastCallbackPayload, now);
    }

    public EsignSigner markProviderSmsNotice(
            EsignProviderSmsNoticeStatus providerSmsNoticeStatus,
            String providerSmsNoticeFailureReason,
            Instant now
    ) {
        Objects.requireNonNull(providerSmsNoticeStatus, "providerSmsNoticeStatus must not be null");
        return copy(status, providerSignerId, providerAccountId, providerOrganizationId, signUrl, signUrlExpiresAt,
                providerSmsNoticeStatus, now, providerSmsNoticeFailureReason, signedAt, rejectedAt, rejectReason,
                lastCallbackPayload, now);
    }

    public EsignSigner markSigned(Map<String, Object> callbackPayload, Instant signedAt, Instant now) {
        requireReadyForCompletion("mark signed");
        Objects.requireNonNull(signedAt, "signedAt must not be null");
        return copy(EsignSignerStatus.SIGNED, providerSignerId, providerAccountId, providerOrganizationId, signUrl,
                signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, signedAt, null, null, callbackPayload, now);
    }

    public EsignSigner markRejected(
            Map<String, Object> callbackPayload, Instant rejectedAt, String rejectReason, Instant now
    ) {
        requireReadyForCompletion("mark rejected");
        Objects.requireNonNull(rejectedAt, "rejectedAt must not be null");
        requireText(rejectReason, "rejectReason must not be blank");
        return copy(EsignSignerStatus.REJECTED, providerSignerId, providerAccountId, providerOrganizationId, signUrl,
                signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, null, rejectedAt, rejectReason, callbackPayload, now);
    }

    public EsignSigner reconcileSigned(Map<String, Object> callbackPayload, Instant signedAt, Instant now) {
        requireNonTerminal("reconcile signed");
        Objects.requireNonNull(signedAt, "signedAt must not be null");
        return copy(EsignSignerStatus.SIGNED, providerSignerId, providerAccountId, providerOrganizationId, signUrl,
                signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, signedAt, null, null, callbackPayload, now);
    }

    public EsignSigner reconcileExpired(Map<String, Object> callbackPayload, Instant now) {
        requireNonTerminal("reconcile expired");
        return copy(EsignSignerStatus.EXPIRED, providerSignerId, providerAccountId, providerOrganizationId, signUrl,
                signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, null, null, null, callbackPayload, now);
    }

    public EsignSigner reconcileCancelled(Map<String, Object> callbackPayload, Instant now) {
        requireNonTerminal("reconcile cancelled");
        return copy(EsignSignerStatus.CANCELLED, providerSignerId, providerAccountId, providerOrganizationId, signUrl,
                signUrlExpiresAt, providerSmsNoticeStatus, providerSmsNoticeUpdatedAt,
                providerSmsNoticeFailureReason, null, null, null, callbackPayload, now);
    }

    @Override
    public String toString() {
        return "EsignSigner[id=" + id + ", tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                + ", flowId=" + flowId + ", signerKey=" + signerKey + ", signerType=" + signerType
                + ", signerRole=" + signerRole + ", mobile=<redacted>, refType=" + refType + ", refId=" + refId
                + ", signOrder=" + signOrder + ", required=" + required + ", status=" + status
                + ", versionNo=" + versionNo + ", createdAt=" + createdAt + ", updatedAt=" + updatedAt + "]";
    }

    private EsignSigner copy(
            EsignSignerStatus nextStatus, String nextProviderSignerId, String nextProviderAccountId,
            String nextProviderOrganizationId, String nextSignUrl, Instant nextSignUrlExpiresAt,
            EsignProviderSmsNoticeStatus nextProviderSmsNoticeStatus, Instant nextProviderSmsNoticeUpdatedAt,
            String nextProviderSmsNoticeFailureReason, Instant nextSignedAt, Instant nextRejectedAt,
            String nextRejectReason, Map<String, Object> nextCallbackPayload, Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return new EsignSigner(
                id, tenantId, sourceAppId, flowId, signerKey, signerType, signerRole, name, mobile, email,
                organizationName, organizationCertNo, legalRepresentativeName, operatorName, operatorMobile, refType,
                refId, signOrder, required, nextStatus, accountSubjectRef, organizationSubjectRef, sealSubjectRef,
                nextProviderSignerId, nextProviderAccountId,
                nextProviderOrganizationId, providerSealId, nextSignUrl, nextSignUrlExpiresAt,
                nextProviderSmsNoticeStatus, nextProviderSmsNoticeUpdatedAt, nextProviderSmsNoticeFailureReason,
                nextSignedAt, nextRejectedAt, nextRejectReason, nextCallbackPayload, versionNo, createdAt, now
        );
    }

    private void requireStatus(EsignSignerStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " signer in status " + status);
        }
    }

    private void requireReadyForCompletion(String action) {
        if (status != EsignSignerStatus.SIGN_URL_READY && status != EsignSignerStatus.SIGNING) {
            throw new IllegalStateException("cannot " + action + " signer in status " + status);
        }
    }

    private void requireNonTerminal(String action) {
        if (status != EsignSignerStatus.PENDING
                && status != EsignSignerStatus.SIGN_URL_READY
                && status != EsignSignerStatus.SIGNING) {
            throw new IllegalStateException("cannot " + action + " signer in status " + status);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireRefType(EsignSubjectRef ref, EsignSubjectRefType expected, String name) {
        if (ref != null && ref.type() != expected) {
            throw new IllegalArgumentException(name + " must have type " + expected);
        }
    }
}
