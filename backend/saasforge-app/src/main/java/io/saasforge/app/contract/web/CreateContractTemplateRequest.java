package io.saasforge.app.contract.web;

public record CreateContractTemplateRequest(
        String templateCode,
        String templateName,
        String bizScene,
        String description
) {
}
