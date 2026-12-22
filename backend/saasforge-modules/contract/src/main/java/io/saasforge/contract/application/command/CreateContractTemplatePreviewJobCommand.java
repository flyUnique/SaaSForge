package io.saasforge.contract.application.command;

import io.saasforge.contract.application.ContractTemplatePreviewJobPayload;
import io.saasforge.contract.domain.ContractSignFieldDefinition;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record CreateContractTemplatePreviewJobCommand(
        long versionNo,
        Long documentTemplateId,
        Long documentRevisionId,
        Long documentMappingId,
        Map<String, Object> sampleData,
        List<ContractSignFieldDefinition> signFields
) {

    public CreateContractTemplatePreviewJobCommand {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        documentTemplateId = positiveId(documentTemplateId, "documentTemplateId");
        documentRevisionId = positiveId(documentRevisionId, "documentRevisionId");
        documentMappingId = positiveId(documentMappingId, "documentMappingId");
        sampleData = ContractTemplatePreviewJobPayload.immutableJsonObject(sampleData);
        signFields = List.copyOf(Objects.requireNonNull(signFields, "signFields must not be null"));
        signFields.forEach(field -> Objects.requireNonNull(field, "signField must not be null"));
    }

    @Override
    public String toString() {
        return "CreateContractTemplatePreviewJobCommand[versionNo=" + versionNo
                + ", sampleData=<redacted>, signFields=<redacted>]";
    }

    private static Long positiveId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
