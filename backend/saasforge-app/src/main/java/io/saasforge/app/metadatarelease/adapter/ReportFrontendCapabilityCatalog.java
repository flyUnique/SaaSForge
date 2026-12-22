package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.renderer.ReportRendererSlotContract;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ReportFrontendCapabilityCatalog {

    private static final String RESOURCE = "/reporting/reportRendererCapabilities.json";
    private static final String CAPABILITY_KIND = "REPORT_RENDERER_FRONTEND";

    private final PortableArtifactJson portableJson;
    private final Map<String, Entry> entries;

    public ReportFrontendCapabilityCatalog(
            ObjectMapper objectMapper,
            PortableArtifactJson portableJson
    ) {
        this.portableJson = Objects.requireNonNull(portableJson, "portableJson");
        ObjectMapper strict = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        try (InputStream input = ReportFrontendCapabilityCatalog.class.getResourceAsStream(RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("REPORT_FRONTEND_CAPABILITY_MANIFEST_MISSING");
            }
            List<Entry> parsed = strict.readValue(input, new TypeReference<>() { });
            entries = parsed.stream()
                    .sorted(Comparator.comparing(Entry::identity))
                    .collect(Collectors.toUnmodifiableMap(
                            Entry::identity, Function.identity(), (left, right) -> {
                                throw new IllegalStateException(
                                        "REPORT_FRONTEND_CAPABILITY_DUPLICATE:" + left.identity());
                            }));
        } catch (IOException exception) {
            throw new IllegalStateException("REPORT_FRONTEND_CAPABILITY_MANIFEST_INVALID", exception);
        }
    }

    public List<CapabilityRequirement> requirements(
            ReportDefinitionPayload payload,
            ReportRendererCatalog backend
    ) {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(backend, "backend");
        if (payload.presentation().viewType() == ReportViewType.WORKBOOK) {
            return List.of();
        }
        String key = payload.presentation().rendererKey();
        String version = payload.presentation().rendererContractVersion();
        ReportRendererDefinition backendDefinition = backend.find(key, version)
                .orElseThrow(() -> failure("REPORT_RELEASE_RENDERER_BACKEND_MISSING"));
        Entry frontend = entries.get(identity(key, version));
        if (frontend == null) {
            throw failure("REPORT_RELEASE_RENDERER_FRONTEND_MISSING");
        }
        if (!frontend.requiredSlots().equals(backendDefinition.requiredSlots())
                || !frontend.optionalSlots().equals(backendDefinition.optionalSlots())
                || !frontend.capabilities().equals(backendDefinition.capabilities())) {
            throw failure("REPORT_RELEASE_RENDERER_CAPABILITY_MISMATCH");
        }
        return List.of(new CapabilityRequirement(
                CAPABILITY_KIND, key, version, portableJson.digestValue(new DigestPayload(
                        frontend.rendererKey(), frontend.contractVersion(),
                        frontend.requiredSlots(), frontend.optionalSlots(),
                        frontend.capabilities().stream()
                                .map(Enum::name)
                                .sorted()
                                .toList()))));
    }

    private static String identity(String key, String version) {
        return key + ":" + version;
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    public record Entry(
            String rendererKey,
            String contractVersion,
            List<ReportRendererSlotContract> requiredSlots,
            List<ReportRendererSlotContract> optionalSlots,
            Set<ReportRendererCapability> capabilities
    ) {
        public Entry {
            if (rendererKey == null || rendererKey.isBlank()
                    || contractVersion == null || contractVersion.isBlank()) {
                throw new IllegalArgumentException("renderer identity is required");
            }
            requiredSlots = List.copyOf(Objects.requireNonNull(requiredSlots, "requiredSlots"));
            optionalSlots = List.copyOf(Objects.requireNonNull(optionalSlots, "optionalSlots"));
            capabilities = Set.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
        }

        private String identity() {
            return ReportFrontendCapabilityCatalog.identity(rendererKey, contractVersion);
        }
    }

    private record DigestPayload(
            String rendererKey,
            String contractVersion,
            List<ReportRendererSlotContract> requiredSlots,
            List<ReportRendererSlotContract> optionalSlots,
            List<String> capabilities
    ) {
    }
}
