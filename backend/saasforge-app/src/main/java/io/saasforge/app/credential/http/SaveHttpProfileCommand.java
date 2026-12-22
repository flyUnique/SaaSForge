package io.saasforge.app.credential.http;

import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.model.HttpAuthType;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public record SaveHttpProfileCommand(String profileCode, String profileName, URI baseUrl,
        List<String> allowedPathPatterns, Set<String> allowedMethods, Set<String> allowedHeaderNames,
        boolean allowPrivateNetwork, HttpAuthType authType, HttpAuthOptions authOptions,
        HttpCredentialSelection selection, Duration timeout, Long versionNo) {
    public SaveHttpProfileCommand {
        if (authType == null) throw new IllegalArgumentException("HTTP_AUTH_TYPE_REQUIRED");
        authOptions = authOptions == null ? HttpAuthOptions.empty() : authOptions;
        authOptions.validateFor(authType);
        selection = selection == null ? HttpCredentialSelection.empty() : selection;
        if (authType == HttpAuthType.NONE && selection.credentialId() != null
                || authType != HttpAuthType.NONE && selection.credentialId() == null) {
            throw new IllegalArgumentException("HTTP_CREDENTIAL_SELECTION_REQUIRED");
        }
        boolean oauth = authType == HttpAuthType.OAUTH2_CLIENT_CREDENTIALS || authType == HttpAuthType.OAUTH2_AUTHORIZATION_CODE;
        if (!oauth && (selection.oauthConnectionId() != null || !selection.scopes().isEmpty() || selection.audience() != null)
                || authType == HttpAuthType.OAUTH2_AUTHORIZATION_CODE && selection.oauthConnectionId() == null
                || authType == HttpAuthType.OAUTH2_CLIENT_CREDENTIALS && selection.oauthConnectionId() != null) {
            throw new IllegalArgumentException("HTTP_OAUTH_SELECTION_INVALID");
        }
    }
}
