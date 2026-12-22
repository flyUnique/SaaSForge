package io.saasforge.app.contract.web;

public record UpdateContractTemplateRequest(
        String versionNo,
        String templateName,
        String bizScene,
        String description
) {
}
