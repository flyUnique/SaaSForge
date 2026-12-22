package io.saasforge.app.esign.web;

import io.saasforge.esign.application.EsignCreateFlowResult;
import io.saasforge.esign.application.EsignFlowView;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.domain.EsignSignerType;

import java.time.Instant;
import java.util.List;

public record EsignFlowResponse(
        Long flowId,
        String flowNo,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        String signedFileCode,
        EsignFlowStatus status,
        EsignSignMode signMode,
        Long jobId,
        List<SignerResponse> signers,
        List<SignFieldResponse> signFields,
        Instant expiresAt,
        Instant completedAt,
        Instant rejectedAt,
        Instant cancelledAt,
        Instant archivedAt,
        String lastError
) {

    public static EsignFlowResponse from(EsignCreateFlowResult result) {
        return new EsignFlowResponse(
                result.flowId(),
                result.flowNo(),
                null,
                null,
                null,
                null,
                null,
                result.status(),
                null,
                result.jobId(),
                List.of(),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    public static EsignFlowResponse from(EsignFlowView view) {
        return new EsignFlowResponse(
                view.flowId(),
                view.flowNo(),
                view.provider(),
                view.bizType(),
                view.bizId(),
                view.sourceFileCode(),
                view.signedFileCode(),
                view.status(),
                view.signMode(),
                null,
                view.signerRecords().stream().map(SignerResponse::from).toList(),
                view.signFieldRecords().stream().map(SignFieldResponse::from).toList(),
                view.expiresAt(),
                view.completedAt(),
                view.rejectedAt(),
                view.cancelledAt(),
                view.archivedAt(),
                view.lastError()
        );
    }

    public record SignerResponse(
            Long signerId,
            String signerKey,
            EsignSignerType signerType,
            String signerRole,
            String name,
            String organizationName,
            String legalRepresentativeName,
            String operatorName,
            String refType,
            String refId,
            Integer signOrder,
            boolean required,
            EsignSignerStatus status,
            String signUrl,
            Instant signUrlExpiresAt,
            EsignProviderSmsNoticeStatus providerSmsNoticeStatus,
            Instant providerSmsNoticeUpdatedAt,
            String providerSmsNoticeFailureReason,
            Instant signedAt,
            Instant rejectedAt,
            String rejectReason
    ) {

        private static SignerResponse from(EsignSigner signer) {
            return new SignerResponse(
                    signer.id(),
                    signer.signerKey(),
                    signer.signerType(),
                    signer.signerRole(),
                    signer.name(),
                    signer.organizationName(),
                    signer.legalRepresentativeName(),
                    signer.operatorName(),
                    signer.refType(),
                    signer.refId(),
                    signer.signOrder(),
                    signer.required(),
                    signer.status(),
                    signer.signUrl(),
                    signer.signUrlExpiresAt(),
                    signer.providerSmsNoticeStatus(),
                    signer.providerSmsNoticeUpdatedAt(),
                    signer.providerSmsNoticeFailureReason(),
                    signer.signedAt(),
                    signer.rejectedAt(),
                    signer.rejectReason()
            );
        }
    }

    public record SignFieldResponse(
            Long fieldId,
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
            String keywordOffsetY
    ) {

        private static SignFieldResponse from(EsignSignField signField) {
            return new SignFieldResponse(
                    signField.id(),
                    signField.signerId(),
                    signField.fieldKey(),
                    signField.action(),
                    signField.positionType(),
                    signField.pageNo(),
                    signField.x(),
                    signField.y(),
                    signField.width(),
                    signField.height(),
                    signField.keyword(),
                    signField.keywordOffsetX(),
                    signField.keywordOffsetY()
            );
        }
    }
}
