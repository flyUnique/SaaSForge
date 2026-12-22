package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ContractInstanceView(
        Long id,
        Long tenantId,
        Long sourceAppId,
        String bizType,
        String bizId,
        String contractNo,
        Long templateId,
        Long templateVersionId,
        String generatedFileCode,
        String signedFileCode,
        ContractInstanceStatus status,
        String idempotencyKey,
        Long signingEntityId,
        Long signerProfileId,
        Long sealProfileId,
        Map<String, Object> variableSnapshot,
        Map<String, Object> signingEntitySnapshot,
        List<Map<String, Object>> signerSnapshot,
        Map<String, Object> signingPolicySnapshot,
        List<Map<String, Object>> signFieldSnapshot,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public static ContractInstanceView from(ContractInstance instance) {
        return new ContractInstanceView(
                instance.id(), instance.tenantId(), instance.sourceAppId(), instance.bizType(), instance.bizId(),
                instance.contractNo(), instance.templateId(), instance.templateVersionId(),
                instance.generatedFileCode(), instance.signedFileCode(), instance.status(), instance.idempotencyKey(),
                instance.signingEntityId(), instance.signerProfileId(), instance.sealProfileId(),
                instance.variableSnapshot(), instance.signingEntitySnapshot(), instance.signerSnapshot(),
                instance.signingPolicySnapshot(), instance.signFieldSnapshot(), instance.createdAt(),
                instance.updatedAt(), instance.versionNo()
        );
    }
}
