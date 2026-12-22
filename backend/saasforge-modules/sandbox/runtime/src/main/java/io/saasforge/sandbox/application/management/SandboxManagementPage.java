package io.saasforge.sandbox.application.management;

import java.util.List;
import java.util.Objects;

public record SandboxManagementPage<T>(
        List<T> items,
        String nextCursor
) {

    public SandboxManagementPage {
        Objects.requireNonNull(items, "items must not be null");
        items = List.copyOf(items);
        if (nextCursor != null && nextCursor.isBlank()) {
            nextCursor = null;
        }
    }
}
