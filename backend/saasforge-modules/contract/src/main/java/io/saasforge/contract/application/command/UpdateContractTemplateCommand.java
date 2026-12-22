package io.saasforge.contract.application.command;

public record UpdateContractTemplateCommand(
        Long templateId,
        long versionNo,
        String templateName,
        String bizScene,
        String description
) { }
