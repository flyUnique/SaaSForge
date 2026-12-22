package io.saasforge.app.auth.external;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.token.AuthTokenException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ExternalLoginProviderRegistry {
    private final List<ExternalLoginProvider> orderedProviders;
    private final Map<String, ExternalLoginProvider> providers;

    public ExternalLoginProviderRegistry(List<ExternalLoginProvider> providers) {
        var byCode = new HashMap<String, ExternalLoginProvider>();
        for (var provider : providers) {
            if (provider == null || provider.code() == null || provider.code().isBlank()
                    || provider.displayName() == null || provider.displayName().isBlank()
                    || byCode.putIfAbsent(provider.code(), provider) != null) {
                throw new IllegalArgumentException("External login providers must have unique non-blank codes and labels");
            }
        }
        this.orderedProviders = List.copyOf(providers);
        this.providers = Map.copyOf(byCode);
    }

    public List<ExternalLoginProvider> available(AppClientContext client) {
        return orderedProviders.stream().filter(provider -> provider.available(client)).toList();
    }

    public ExternalLoginProvider require(String code) {
        if (code == null || code.isBlank()) throw unavailable();
        var provider = providers.get(code);
        if (provider == null) throw unavailable();
        return provider;
    }

    private static AuthTokenException unavailable() {
        return new AuthTokenException("External login provider is unavailable");
    }
}
