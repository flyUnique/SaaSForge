package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.bi.application.port.BiDashboardRendererDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Empty deployments accept GRID only. No configuration or request can register code. */
public final class RegisteredBiDashboardRenderers implements BiDashboardRendererCatalogPort {
    private final Map<String, BiDashboardRendererDefinition> definitions;

    public RegisteredBiDashboardRenderers(Collection<BiDashboardRendererDefinition> deployed) {
        var indexed = new LinkedHashMap<String, BiDashboardRendererDefinition>();
        for (var definition : Objects.requireNonNull(deployed, "deployed")) {
            Objects.requireNonNull(definition, "definition");
            if (indexed.putIfAbsent(definition.rendererKey(), definition) != null)
                throw new IllegalArgumentException("BI_DASHBOARD_RENDERER_DUPLICATE");
        }
        definitions = Map.copyOf(indexed);
    }

    public Optional<BiDashboardRendererDefinition> find(String rendererKey) {
        return Optional.ofNullable(definitions.get(Objects.requireNonNull(rendererKey, "rendererKey")));
    }
}
