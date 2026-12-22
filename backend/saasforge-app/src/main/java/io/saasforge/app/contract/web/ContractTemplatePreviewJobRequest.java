package io.saasforge.app.contract.web;

import io.saasforge.contract.domain.ContractSignFieldDefinition;

import java.util.List;
import java.util.Map;

public record ContractTemplatePreviewJobRequest(
        String versionNo,
        String documentTemplateId,
        String documentRevisionId,
        String documentMappingId,
        Map<String, Object> sampleData,
        List<ContractSignFieldDefinition> signFields
) {
}
