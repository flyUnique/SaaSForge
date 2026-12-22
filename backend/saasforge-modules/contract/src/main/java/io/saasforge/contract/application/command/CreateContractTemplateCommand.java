package io.saasforge.contract.application.command;

public record CreateContractTemplateCommand(
        String templateCode,
        String templateName,
        String bizScene,
        String description
) {
}
