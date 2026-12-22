package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class RegisteredCredentialConsumers {
    private final Map<String, CredentialConsumerAuthorizationPort> providers;

    private final Map<String, ScopedCredentialConsumerPort> scopedProviders;

    public RegisteredCredentialConsumers(Collection<CredentialConsumerAuthorizationPort> providers) {
        this(providers, java.util.List.of());
    }

    public RegisteredCredentialConsumers(Collection<CredentialConsumerAuthorizationPort> providers,
            Collection<ScopedCredentialConsumerPort> scopedProviders) {
        var registered = new HashMap<String, CredentialConsumerAuthorizationPort>();
        for (var provider : providers) {
            CredentialConsumerRef.requireType(provider.consumerType());
            if (registered.putIfAbsent(provider.consumerType(), provider) != null) {
                throw new IllegalArgumentException("CREDENTIAL_CONSUMER_DUPLICATE");
            }
        }
        this.providers = Map.copyOf(registered);
        var scoped = new HashMap<String, ScopedCredentialConsumerPort>();
        for (var provider : scopedProviders) {
            CredentialConsumerRef.requireType(provider.consumerType());
            if (scoped.putIfAbsent(provider.consumerType(), provider) != null) {
                throw new IllegalArgumentException("CREDENTIAL_CONSUMER_DUPLICATE");
            }
        }
        this.scopedProviders = Map.copyOf(scoped);
    }

    Optional<ScopedCredentialConsumerPort> findScoped(String type) {
        return Optional.ofNullable(scopedProviders.get(type));
    }

    public ScopedCredentialConsumerPort requireScoped(String type) {
        var provider = scopedProviders.get(type);
        if (provider == null) throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_CONSUMER_UNREGISTERED");
        return provider;
    }

    public CredentialConsumerAuthorizationPort require(String type) {
        var provider = providers.get(type);
        if (provider == null) throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_CONSUMER_UNREGISTERED");
        return provider;
    }
}
