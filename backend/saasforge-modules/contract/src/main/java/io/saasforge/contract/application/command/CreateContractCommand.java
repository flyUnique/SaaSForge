package io.saasforge.contract.application.command;

import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record CreateContractCommand(
        SecurityContext context,
        String bizType,
        String bizId,
        String contractTemplateCode,
        Map<String, Object> variables,
        List<ContractSignerInput> businessSigners,
        Long signingEntityId,
        Long signingAuthorizationId,
        Long sealProfileId,
        String idempotencyKey
) {
    public CreateContractCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        contractTemplateCode = requireText(contractTemplateCode, "contractTemplateCode");
        variables = Map.copyOf(variables == null ? Map.of() : variables);
        businessSigners = List.copyOf(businessSigners == null ? List.of() : businessSigners);
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
