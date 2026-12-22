package io.saasforge.ai.adapter.config;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

public final class CatalogAiModelProfileRegistry implements AiModelProfileRegistry {
    private final AiModelProfileCatalogRepository repository;
    private final AiProperties properties;
    private final PropertiesAiModelProfileRegistry defaults;
    public CatalogAiModelProfileRegistry(AiModelProfileCatalogRepository repository, AiProperties properties) {
        this.repository = Objects.requireNonNull(repository); this.properties = Objects.requireNonNull(properties);
        this.defaults = new PropertiesAiModelProfileRegistry(properties);
    }
    @Override public AiModelProfile resolve(Long appId, String code) {
        AiManagedModelProfile.requireId(appId, "appId");
        String key = AiManagedModelProfile.requireCode(code);
        if (!hasProvider()) throw new IllegalArgumentException("AI model profile is unavailable: gateway is not configured");
        return repository.find(appId, key).map(this::requireEnabled)
                .or(() -> defaults.findAvailable(appId, key)).or(() -> properties.gatewayModelCatalogKey()
                .flatMap(gateway -> repository.findGlobalGatewayModel(gateway, key))
                .map(this::requireEnabled))
                .orElseThrow(() -> new IllegalArgumentException("AI model profile is unavailable: " + key));
    }
    @Override public List<AiModelProfile> listAvailable(Long appId) {
        AiManagedModelProfile.requireId(appId, "appId");
        if (!hasProvider()) return List.of();
        var effective = new LinkedHashMap<String, AiModelProfile>();
        properties.gatewayModelCatalogKey().ifPresent(gateway -> repository.listGlobalGatewayModels(gateway).stream()
                .filter(AiManagedModelProfile::enabled).map(this::requireEnabled)
                .forEach(model -> effective.put(model.code(), model)));
        defaults.listAvailable(appId).forEach(profile -> effective.put(profile.code(), profile));
        repository.list(appId).forEach(model -> {
            effective.remove(model.code());
            if (model.enabled()) effective.put(model.code(), model.settings().toProfile(model.code(), properties.getProvider()));
        });
        return effective.values().stream().sorted(Comparator.comparing(AiModelProfile::code)).toList();
    }
    private boolean hasProvider() {
        return properties.getProvider() != null && !properties.getProvider().isBlank();
    }
    private AiModelProfile requireEnabled(AiManagedModelProfile model) {
        if (!model.enabled()) throw new IllegalArgumentException("AI model profile is disabled: " + model.code());
        return model.settings().toProfile(model.code(), properties.getProvider());
    }
}
