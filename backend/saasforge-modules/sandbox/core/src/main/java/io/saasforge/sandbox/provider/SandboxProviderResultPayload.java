package io.saasforge.sandbox.provider;

import java.util.List;
import java.util.Objects;

public sealed interface SandboxProviderResultPayload permits SandboxProviderResultPayload.Empty,
        SandboxProviderResultPayload.ListResult,
        SandboxProviderViews.SandboxProviderInstanceView,
        SandboxProviderViews.SandboxProviderProcessView,
        SandboxProviderViews.SandboxProcessAttachment,
        SandboxProviderViews.SandboxFileStat,
        SandboxProviderViews.SandboxFileReadResult,
        SandboxProviderViews.SandboxFileEntry,
        SandboxProviderViews.SandboxFileWatch,
        SandboxProviderViews.SandboxPortLeaseView,
        SandboxPortHttpResponse,
        SandboxProviderViews.SandboxProviderSnapshotView,
        SandboxProviderUsage {

    record Empty() implements SandboxProviderResultPayload {
    }

    record ListResult(String itemKind, List<SandboxProviderResultPayload> items) implements SandboxProviderResultPayload {

        public ListResult {
            if (itemKind == null || itemKind.isBlank()) {
                throw new IllegalArgumentException("itemKind must not be blank");
            }
            Objects.requireNonNull(items, "items must not be null");
            items.forEach(item -> Objects.requireNonNull(item, "items must not contain null"));
            items = List.copyOf(items);
        }
    }
}
