package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialKind;

import java.net.URI;
import java.util.Objects;
import java.util.Set;

public record BindCredentialCommand(CredentialScope scope, Long credentialId, CredentialConsumerRef consumer,
        String purpose, URI target, CredentialAuthenticationScheme scheme, Long oauthConnectionId,
        Set<String> allowedScopes, String audience, CredentialScope consumerScope,
        CredentialConsumerPolicy consumerPolicy, Long fixedMaterialVersion) {
    public BindCredentialCommand(CredentialScope scope, Long credentialId, CredentialConsumerRef consumer,
            String purpose, URI target, CredentialAuthenticationScheme scheme, Long oauthConnectionId,
            Set<String> allowedScopes, String audience) {
        this(scope, credentialId, consumer, purpose, target, scheme, oauthConnectionId, allowedScopes, audience,
                scope, null, null);
    }

    public BindCredentialCommand(CredentialScope scope, Long credentialId, CredentialScope consumerScope,
            CredentialConsumerRef consumer, String purpose, CredentialConsumerPolicy consumerPolicy,
            CredentialAuthenticationScheme scheme, Long fixedMaterialVersion) {
        this(scope, credentialId, consumer, purpose, null, scheme, null, Set.of(), null, consumerScope,
                Objects.requireNonNull(consumerPolicy), fixedMaterialVersion);
    }

    public BindCredentialCommand {
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        Objects.requireNonNull(consumer);
        Objects.requireNonNull(consumerScope);
        Objects.requireNonNull(scheme);
        allowedScopes = Set.copyOf(allowedScopes);
        if (consumerPolicy == null) {
            HttpsOrigins.canonical(target);
            if (!scope.equals(consumerScope) || fixedMaterialVersion != null || scheme.nativeTargetKind() != null) {
                throw new IllegalArgumentException("CREDENTIAL_LEGACY_BINDING_INVALID");
            }
        } else if (target != null || oauthConnectionId != null || scheme.kind() == CredentialKind.OAUTH2_CLIENT
                || !allowedScopes.isEmpty() || audience != null || !consumerPolicy.target().accepts(scheme)) {
            throw new IllegalArgumentException("CREDENTIAL_SCOPED_BINDING_INVALID");
        }
        if (fixedMaterialVersion != null) CredentialValues.positiveVersion(fixedMaterialVersion);
        if (purpose == null || !purpose.matches("[A-Z][A-Z0-9_]{0,31}")) {
            throw new IllegalArgumentException("CREDENTIAL_PURPOSE_INVALID");
        }
    }

    public boolean scoped() { return consumerPolicy != null; }
}
