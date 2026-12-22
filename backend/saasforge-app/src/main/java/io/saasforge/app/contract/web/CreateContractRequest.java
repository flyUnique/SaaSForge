package io.saasforge.app.contract.web;

import io.saasforge.esign.domain.EsignSignerType;

import java.util.List;
import java.util.Map;

public record CreateContractRequest(
        String bizType,
        String bizId,
        String contractTemplateCode,
        Map<String, Object> variables,
        List<BusinessSignerRequest> businessSigners,
        String signingEntityId,
        String signingAuthorizationId,
        String sealProfileId,
        String idempotencyKey
) {

    public record BusinessSignerRequest(
            String signerKey,
            EsignSignerType signerType,
            String name,
            String mobile,
            String email,
            String organizationName,
            String organizationRegistrationNo,
            String legalRepresentativeName,
            String operatorName,
            String refType,
            String refId
    ) {
    }
}
