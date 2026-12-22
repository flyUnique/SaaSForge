package io.saasforge.ai.application;

import java.util.List;
import java.util.Objects;

public record AiInvocationPage(List<AiInvocationView> items, long total, int pageNo, int pageSize) {

    public AiInvocationPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0 || pageNo < 1 || pageSize < 1) {
            throw new IllegalArgumentException("invalid AI invocation page");
        }
    }
}
