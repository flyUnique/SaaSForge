package io.saasforge.agent.application.catalog;

import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.SecurityContext;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class AgentModelProfileCatalogQueryService {

    private final AiModelProfileRegistry registry;
    private final Supplier<AgentModelProfileCompatibilityPort> compatibility;

    public AgentModelProfileCatalogQueryService(
            AiModelProfileRegistry registry,
            Supplier<AgentModelProfileCompatibilityPort> compatibility) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.compatibility = Objects.requireNonNull(compatibility);
    }

    public List<AgentDefinitionViews.ModelProfileView> listAvailable(SecurityContext context) {
        return listAvailable(context, "");
    }

    public List<AgentDefinitionViews.ModelProfileView> listAvailable(SecurityContext context, String search) {
        Objects.requireNonNull(context, "context must not be null");
        String query = Objects.requireNonNull(search, "search must not be null").strip().toLowerCase(Locale.ROOT);
        if (query.length() > 256) throw new IllegalArgumentException("Model search is too long");
        return registry.listAvailable(context.appId()).stream()
                .filter(profile -> profile.code().toLowerCase(Locale.ROOT).contains(query)
                        || profile.modelName().toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparing(AiModelProfile::code))
                .filter(profile -> supported(context, profile.code()))
                .map(AgentModelProfileCatalogQueryService::view)
                .toList();
    }

    private boolean supported(SecurityContext context, String code) {
        AgentModelProfileCompatibilityPort current = compatibility.get();
        if (current == null) return false;
        try {
            current.requireCompatible(
                    context,
                    code,
                    Set.of(
                            AiProviderCapability.MULTI_MESSAGE,
                            AiProviderCapability.NATIVE_TOOL_CALLING,
                            AiProviderCapability.STRUCTURED_OUTPUT));
            return true;
        } catch (ApplicationException failure) {
            if ("AGENT_MODEL_PROFILE_UNSUPPORTED".equals(failure.errorCode())) return false;
            throw failure;
        }
    }

    private static AgentDefinitionViews.ModelProfileView view(AiModelProfile profile) {
        return new AgentDefinitionViews.ModelProfileView(
                profile.code(), profile.maxInputTokens(), profile.maxOutputTokens());
    }
}
