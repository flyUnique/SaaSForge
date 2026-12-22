package io.saasforge.contract.application;

import java.util.List;
import java.util.Objects;

public record ContractInstancePage(List<ContractInstanceView> items, long total) {

    public ContractInstancePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
