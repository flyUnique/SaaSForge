package io.saasforge.app.contract.web;

import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.esign.domain.EsignSignMode;

import java.util.List;
import java.util.Map;

public record SaveContractTemplateVersionRequest(
        String versionName,
        String versionNo,
        String documentTemplateId,
        String documentRevisionId,
        String documentMappingId,
        Map<String, Object> variableSchema,
        List<ContractSignerDefinition> signerSchema,
        List<ContractSignFieldDefinition> signFieldSchema,
        Map<String, Object> sampleData,
        EsignSignMode signMode,
        Integer signDeadlineDays,
        Boolean allowRuntimeSelection,
        List<EntityOptionRequest> entityOptions,
        List<SignerOptionRequest> signerOptions,
        List<SealOptionRequest> sealOptions,
        String changeSummary,
        String previewId,
        String previewPdfChecksum
) {

    public record EntityOptionRequest(String signingEntityId, boolean defaultOption) {
    }

    public record SignerOptionRequest(String signingAuthorizationId, boolean defaultOption) {
    }

    public record SealOptionRequest(String sealProfileId, boolean defaultOption) {
    }
}
