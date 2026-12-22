package io.saasforge.reporting.domain.renderer;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ReportRendererDefinition(
        String rendererKey,
        String contractVersion,
        String displayName,
        String description,
        List<ReportRendererSlotContract> requiredSlots,
        List<ReportRendererSlotContract> optionalSlots,
        Set<ReportRendererCapability> capabilities,
        JsonNode configSchema,
        JsonNode defaultConfig
) {

    public ReportRendererDefinition {
        if (rendererKey == null || !rendererKey.matches("[a-z][a-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("rendererKey must match [a-z][a-z0-9_]{0,63}");
        }
        if (contractVersion == null || contractVersion.isBlank()) {
            throw new IllegalArgumentException("contractVersion is required");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName is required");
        }
        requiredSlots = List.copyOf(Objects.requireNonNull(requiredSlots, "requiredSlots"));
        optionalSlots = List.copyOf(Objects.requireNonNull(optionalSlots, "optionalSlots"));
        capabilities = Set.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
        configSchema = Objects.requireNonNull(configSchema, "configSchema");
        defaultConfig = Objects.requireNonNull(defaultConfig, "defaultConfig");
    }
}
