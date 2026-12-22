package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialValues;

import java.net.URI;
import java.util.Map;
import java.util.Set;

/** Public provider policy. Client secret/key and all short-lived protocol secrets are stored separately. */
public record OAuthClientConfiguration(URI issuer, String clientId, GrantType grantType,
        CredentialMaterial.ClientAuthentication clientAuthentication, Endpoints endpoints, Set<String> allowedScopes,
        Set<String> allowedAudiences, TokenPolicy tokenPolicy, AuthorizationPolicy authorizationPolicy) {
    public enum GrantType { CLIENT_CREDENTIALS, AUTHORIZATION_CODE }
    public enum ResponseMode { QUERY, FORM_POST }
    public enum AudienceParameter { NONE, AUDIENCE, RESOURCE }

    public OAuthClientConfiguration {
        OAuthValues.endpoint(issuer,512);
        OAuthValues.text(clientId,512);
        if (grantType == null || clientAuthentication == null || endpoints == null || tokenPolicy == null || authorizationPolicy == null) {
            throw new IllegalArgumentException("OAUTH_CONFIGURATION_REQUIRED");
        }
        allowedScopes = OAuthScopes.validated(allowedScopes);
        allowedAudiences = OAuthValues.audiences(allowedAudiences);
        if (authorizationPolicy.audienceParameter() == AudienceParameter.NONE && allowedAudiences.size() > 1) {
            throw new IllegalArgumentException("OAUTH_AUDIENCE_PARAMETER_REQUIRED");
        }
        if (authorizationPolicy.audienceParameter() == AudienceParameter.RESOURCE) {
            for (String audience : allowedAudiences) {
                URI resource;
                try { resource = URI.create(audience); }
                catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("OAUTH_RESOURCE_INVALID"); }
                if (!resource.isAbsolute() || resource.getRawFragment() != null || resource.getRawUserInfo() != null) {
                    throw new IllegalArgumentException("OAUTH_RESOURCE_INVALID");
                }
            }
        }
        if (grantType == GrantType.CLIENT_CREDENTIALS) {
            if (clientAuthentication == CredentialMaterial.ClientAuthentication.NONE) {
                throw new IllegalArgumentException("OAUTH_CLIENT_AUTHENTICATION_REQUIRED");
            }
            if (endpoints.authorization() != null || endpoints.redirect() != null
                    || authorizationPolicy.responseMode() != ResponseMode.QUERY || authorizationPolicy.supportsIssuerParameter()
                    || !authorizationPolicy.parameters().isEmpty()) throw new IllegalArgumentException("OAUTH_CLIENT_POLICY_INCOMPATIBLE");
        } else if (endpoints.authorization() == null || endpoints.redirect() == null) {
            throw new IllegalArgumentException("OAUTH_AUTHORIZATION_ENDPOINT_REQUIRED");
        }
        if (clientAuthentication != CredentialMaterial.ClientAuthentication.PRIVATE_KEY_JWT && authorizationPolicy.assertionKeyId() != null) {
            throw new IllegalArgumentException("OAUTH_ASSERTION_KEY_ID_UNEXPECTED");
        }
    }

    public record Endpoints(URI authorization, URI token, URI revocation, URI redirect) {
        public Endpoints {
            OAuthValues.endpoint(token,1024);
            if (authorization != null) OAuthValues.endpoint(authorization,1024);
            if (revocation != null) OAuthValues.endpoint(revocation,1024);
            if (redirect != null) OAuthValues.endpoint(redirect,1024);
        }
    }

    public record TokenPolicy(Long fixedTtlSeconds, int timeoutSeconds, int maximumResponseBytes, Long tlsBindingId,
            boolean allowPrivateNetwork, boolean certificateBoundAccessTokens) {
        public TokenPolicy {
            if (fixedTtlSeconds != null && (fixedTtlSeconds <= 0 || fixedTtlSeconds > OAuthTokenResponse.MAX_EXPIRY_SECONDS)
                    || timeoutSeconds < 1 || timeoutSeconds > 30 || maximumResponseBytes < 1 || maximumResponseBytes > 256 * 1024) {
                throw new IllegalArgumentException("OAUTH_TOKEN_POLICY_INVALID");
            }
            if (tlsBindingId != null) CredentialValues.id(tlsBindingId);
            if (certificateBoundAccessTokens && tlsBindingId == null) throw new IllegalArgumentException("OAUTH_TOKEN_TLS_REQUIRED");
        }
    }

    public record AuthorizationPolicy(ResponseMode responseMode, boolean supportsIssuerParameter,
            AudienceParameter audienceParameter, String assertionKeyId, Map<String,String> parameters) {
        private static final Set<String> PUBLIC_PARAMETERS = Set.of("access_type","prompt","login_hint","include_granted_scopes",
                "domain_hint","organization","max_age");
        public AuthorizationPolicy {
            if (responseMode == null || audienceParameter == null || parameters == null) throw new IllegalArgumentException("OAUTH_AUTHORIZATION_POLICY_REQUIRED");
            if (assertionKeyId != null) OAuthValues.text(assertionKeyId,128);
            if (parameters.size() > PUBLIC_PARAMETERS.size()) throw new IllegalArgumentException("OAUTH_AUTHORIZATION_PARAMETERS_INVALID");
            parameters.forEach((key,value) -> {
                if (!PUBLIC_PARAMETERS.contains(key) || value == null || value.isBlank() || value.length() > 512
                        || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("OAUTH_AUTHORIZATION_PARAMETERS_INVALID");
            });
            parameters = Map.copyOf(parameters);
        }
    }

}
