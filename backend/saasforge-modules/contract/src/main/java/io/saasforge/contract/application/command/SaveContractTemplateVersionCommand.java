package io.saasforge.contract.application.command;

import io.saasforge.esign.domain.EsignSignMode;

import java.util.List;

public record SaveContractTemplateVersionCommand(
        Long versionId,
        long rowVersionNo,
        String versionName,
        Long documentTemplateId,
        Long documentRevisionId,
        Long documentMappingId,
        String variableSchemaJson,
        String signerSchemaJson,
        String signFieldSchemaJson,
        String sampleDataJson,
        EsignSignMode signMode,
        int signDeadlineDays,
        boolean allowRuntimeSelection,
        List<EntityOptionInput> entityOptions,
        List<SignerOptionInput> signerOptions,
        List<SealOptionInput> sealOptions,
        String changeSummary,
        String previewId,
        String previewPdfChecksum
) {
    public SaveContractTemplateVersionCommand {
        entityOptions = List.copyOf(entityOptions == null ? List.of() : entityOptions);
        signerOptions = List.copyOf(signerOptions == null ? List.of() : signerOptions);
        sealOptions = List.copyOf(sealOptions == null ? List.of() : sealOptions);
    }

    @Override
    public String toString() {
        return "SaveContractTemplateVersionCommand[versionId=" + versionId
                + ", rowVersionNo=" + rowVersionNo
                + ", versionName=" + versionName
                + ", documentTemplateId=" + documentTemplateId
                + ", documentMappingId=" + documentMappingId
                + ", schemas=<redacted>, signMode=" + signMode
                + ", signDeadlineDays=" + signDeadlineDays
                + ", allowRuntimeSelection=" + allowRuntimeSelection
                + ", entityOptionCount=" + entityOptions.size()
                + ", signerOptionCount=" + signerOptions.size()
                + ", sealOptionCount=" + sealOptions.size()
                + ", previewId=" + (previewId == null ? null : "<redacted>")
                + ", previewPdfChecksum=" + (previewPdfChecksum == null ? null : "<redacted>") + "]";
    }

    public record EntityOptionInput(Long signingEntityId, boolean defaultOption) {
    }

    public record SignerOptionInput(Long signingAuthorizationId, boolean defaultOption) {
    }

    public record SealOptionInput(Long sealProfileId, boolean defaultOption) {
    }
}
