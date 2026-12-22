package io.saasforge.retention.core;

import java.util.List;
import java.util.Objects;

/** Public resource and its ordered internal cleanup stages. */
public record RetentionTargetView(String targetCode, RetentionResourceScope resourceScope, List<RetentionPolicyView> stages, boolean holdsSupported) {
    public RetentionTargetView(String targetCode, RetentionResourceScope resourceScope, List<RetentionPolicyView> stages) {
        this(targetCode, resourceScope, stages, true);
    }
    public RetentionTargetView {
        if (targetCode == null || targetCode.isBlank()) {
            throw new IllegalArgumentException("targetCode must not be blank");
        }
        Objects.requireNonNull(resourceScope, "resourceScope must not be null");
        stages = List.copyOf(stages);
        if (stages.isEmpty()) {
            throw new IllegalArgumentException("resource must have cleanup stages");
        }
    }
}
