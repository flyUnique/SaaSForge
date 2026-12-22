package io.saasforge.app.contract.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.contract.application.ContractInstanceView;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.esign.application.EsignFlowView;
import io.saasforge.esign.domain.EsignFlowStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ContractInstanceResponse(
        Long id,
        String bizType,
        String bizId,
        String contractNo,
        Long templateId,
        Long templateVersionId,
        String generatedFileCode,
        String signedFileCode,
        ContractInstanceStatus status,
        Long signingEntityId,
        Long signerProfileId,
        Long sealProfileId,
        Map<String, Object> variableSnapshot,
        Map<String, Object> signingEntitySnapshot,
        List<Map<String, Object>> signerSnapshot,
        Map<String, Object> signingPolicySnapshot,
        List<Map<String, Object>> signFieldSnapshot,
        LatestSigningAttemptResponse latestSigningAttempt,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    private static final int FAILURE_REASON_MAX_LENGTH = 240;

    static ContractInstanceResponse from(ContractInstanceView instance) {
        return new ContractInstanceResponse(
                instance.id(), instance.bizType(), instance.bizId(), instance.contractNo(), instance.templateId(),
                instance.templateVersionId(), instance.generatedFileCode(), instance.signedFileCode(),
                instance.status(), instance.signingEntityId(), instance.signerProfileId(), instance.sealProfileId(),
                instance.variableSnapshot(), instance.signingEntitySnapshot(), instance.signerSnapshot(),
                instance.signingPolicySnapshot(), instance.signFieldSnapshot(), null, instance.createdAt(),
                instance.updatedAt(), instance.versionNo()
        );
    }

    static ContractInstanceResponse from(ContractInstanceView instance, EsignFlowView latestFlow) {
        ContractInstanceResponse base = from(instance);
        return new ContractInstanceResponse(
                base.id(), base.bizType(), base.bizId(), base.contractNo(), base.templateId(),
                base.templateVersionId(), base.generatedFileCode(), base.signedFileCode(), base.status(),
                base.signingEntityId(), base.signerProfileId(), base.sealProfileId(), base.variableSnapshot(),
                base.signingEntitySnapshot(), base.signerSnapshot(), base.signingPolicySnapshot(),
                base.signFieldSnapshot(), LatestSigningAttemptResponse.from(latestFlow), base.createdAt(),
                base.updatedAt(), base.versionNo()
        );
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LatestSigningAttemptResponse(
            EsignFlowStatus status,
            String failureReason
    ) {
        static LatestSigningAttemptResponse from(EsignFlowView flow) {
            return flow == null ? null : new LatestSigningAttemptResponse(
                    flow.status(), ContractInstanceResponse.failureReason(flow)
            );
        }
    }

    private static String failureReason(EsignFlowView flow) {
        if (!isFailedSigningAttempt(flow.status())) {
            return null;
        }
        String value = flow.lastError();
        if (value == null || value.isBlank()) {
            return null;
        }
        String compact = value.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").trim();
        String redacted = compact
                .replaceAll("(?i)https?://\\S+", "<redacted-url>")
                .replaceAll("(?i)(provider\\s*file\\s*id|providerFileId|fileId)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>")
                .replaceAll("(?i)(provider\\s*flow\\s*id|providerFlowId|signFlowId)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>")
                .replaceAll("(?i)(sign\\s*url|signUrl|downloadUrl|uploadUrl)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>");
        if (redacted.length() <= FAILURE_REASON_MAX_LENGTH) {
            return redacted;
        }
        return redacted.substring(0, FAILURE_REASON_MAX_LENGTH) + "...";
    }

    private static boolean isFailedSigningAttempt(EsignFlowStatus status) {
        return status == EsignFlowStatus.FAILED
                || status == EsignFlowStatus.REJECTED
                || status == EsignFlowStatus.EXPIRED
                || status == EsignFlowStatus.CANCELLED;
    }
}
