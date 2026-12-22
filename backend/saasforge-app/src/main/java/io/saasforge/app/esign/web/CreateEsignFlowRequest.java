package io.saasforge.app.esign.web;

import java.time.Instant;
import java.util.List;

public record CreateEsignFlowRequest(
        String bizType,
        String bizId,
        String sourceFileCode,
        String signMode,
        List<SignerRequest> signers,
        List<SignFieldRequest> signFields,
        Instant expiresAt,
        String idempotencyKey
) {

    public CreateEsignFlowRequest {
        if (signMode == null) {
            throw new IllegalArgumentException("signMode must not be null");
        }
        if (signers == null) {
            throw new IllegalArgumentException("signers must not be null");
        }
        if (signFields == null) {
            throw new IllegalArgumentException("signFields must not be null");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null");
        }
        signers = List.copyOf(signers);
        signFields = List.copyOf(signFields);
    }

    public record SignerRequest(
            String signerKey,
            String signerType,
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
            boolean required
    ) {
    }

    public record SignFieldRequest(
            String fieldKey,
            String signerKey,
            String action,
            String positionType,
            Integer pageNo,
            String x,
            String y,
            String width,
            String height,
            String keyword,
            String keywordOffsetX,
            String keywordOffsetY,
            Integer keywordOccurrence
    ) {
    }
}
