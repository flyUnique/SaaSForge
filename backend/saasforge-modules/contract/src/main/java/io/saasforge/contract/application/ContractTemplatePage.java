package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractTemplate;

import java.util.List;
import java.util.Objects;

public record ContractTemplatePage(List<ContractTemplate> items, long total) {

    public ContractTemplatePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
