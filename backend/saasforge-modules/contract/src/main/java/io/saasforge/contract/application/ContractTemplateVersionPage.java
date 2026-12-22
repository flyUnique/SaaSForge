package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractTemplateVersion;

import java.util.List;
import java.util.Objects;

public record ContractTemplateVersionPage(List<ContractTemplateVersion> items, long total) {

    public ContractTemplateVersionPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
