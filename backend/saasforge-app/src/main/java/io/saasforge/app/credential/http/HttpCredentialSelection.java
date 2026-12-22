package io.saasforge.app.credential.http;

import io.saasforge.credential.core.model.CredentialValues;

import java.util.Set;

public record HttpCredentialSelection(Long credentialId, Long tlsCredentialId, Long oauthConnectionId,
        Set<String> scopes, String audience) {
    public HttpCredentialSelection {
        if (credentialId != null) CredentialValues.id(credentialId);
        if (tlsCredentialId != null) CredentialValues.id(tlsCredentialId);
        if (oauthConnectionId != null) CredentialValues.id(oauthConnectionId);
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
    public static HttpCredentialSelection empty() { return new HttpCredentialSelection(null, null, null, Set.of(), null); }
}
