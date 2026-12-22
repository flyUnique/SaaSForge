package io.saasforge.contract.application.command;

public record ContractTemplateVersionActionCommand(
        Long versionId,
        long rowVersionNo,
        String reason
) {
}
