package io.saasforge.contract.application.command;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record ResolveContractSigningSelectionCommand(
        SecurityContext context,
        Long templateVersionId,
        Long signingEntityId,
        Long signingAuthorizationId,
        Long sealProfileId
) {
    public ResolveContractSigningSelectionCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        templateVersionId = Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
    }
}
