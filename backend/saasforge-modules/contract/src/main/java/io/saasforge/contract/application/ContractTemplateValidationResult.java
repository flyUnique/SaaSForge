package io.saasforge.contract.application;

import java.util.List;

public record ContractTemplateValidationResult(boolean valid, List<String> errors) {
    public ContractTemplateValidationResult {
        errors = List.copyOf(errors);
        if (valid != errors.isEmpty()) {
            throw new IllegalArgumentException("valid must match whether errors are empty");
        }
    }

    public static ContractTemplateValidationResult validResult() {
        return new ContractTemplateValidationResult(true, List.of());
    }

    public static ContractTemplateValidationResult invalid(List<String> errors) {
        return new ContractTemplateValidationResult(false, errors);
    }
}
