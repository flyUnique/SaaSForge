package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.crypto.EncryptedCredential;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.Map;
import java.util.Set;

final class OAuthEntities {
    private final ObjectMapper json;
    OAuthEntities(ObjectMapper json) { this.json = json; }
    OAuthClientRegistrationEntity entity(OAuthClientRegistration v) {
        var r = new OAuthClientRegistrationEntity();
        r.setId(v.id()); r.setAppId(v.scope().appId()); r.setTenantId(v.scope().tenantId()); r.setCredentialId(v.credentialId());
        var c = v.configuration();
        r.setIssuer(c.issuer().toString()); r.setClientId(c.clientId()); r.setGrantType(c.grantType().name());
        r.setClientAuthentication(c.clientAuthentication().name()); r.setAuthorizationEndpoint(uri(c.endpoints().authorization()));
        r.setTokenEndpoint(uri(c.endpoints().token())); r.setRevocationEndpoint(uri(c.endpoints().revocation())); r.setRedirectUri(uri(c.endpoints().redirect()));
        r.setResponseMode(c.authorizationPolicy().responseMode().name()); r.setSupportsIssuerParameter(c.authorizationPolicy().supportsIssuerParameter());
        r.setAllowedScopes(strings(c.allowedScopes())); r.setAllowedAudiences(strings(c.allowedAudiences()));
        r.setFixedTokenTtlSeconds(c.tokenPolicy().fixedTtlSeconds() == null ? null : Math.toIntExact(c.tokenPolicy().fixedTtlSeconds()));
        r.setTokenTimeoutSeconds(c.tokenPolicy().timeoutSeconds()); r.setMaximumResponseBytes(c.tokenPolicy().maximumResponseBytes());
        r.setTokenTlsBindingId(c.tokenPolicy().tlsBindingId()); r.setAllowPrivateNetwork(c.tokenPolicy().allowPrivateNetwork());
        r.setCertificateBoundAccessTokens(c.tokenPolicy().certificateBoundAccessTokens());
        r.setAudienceParameter(c.authorizationPolicy().audienceParameter().name()); r.setAssertionKeyId(c.authorizationPolicy().assertionKeyId());
        r.setAuthorizationParameters(json.writeValueAsString(c.authorizationPolicy().parameters()));
        r.setPolicyGeneration(v.policyGeneration()); r.setVersionNo(v.versionNo());
        r.setCreatedByType(v.createdBy().type().name()); r.setCreatedById(v.createdBy().id()); r.setCreatedExecutionReference(v.createdBy().executionReference()); r.setCreatedAt(v.createdAt());
        r.setUpdatedByType(v.updatedBy().type().name()); r.setUpdatedById(v.updatedBy().id()); r.setUpdatedExecutionReference(v.updatedBy().executionReference()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    OAuthClientRegistration domain(OAuthClientRegistrationEntity r) {
        var c = new OAuthClientConfiguration(URI.create(r.getIssuer()), r.getClientId(), OAuthClientConfiguration.GrantType.valueOf(r.getGrantType()),
                CredentialMaterial.ClientAuthentication.valueOf(r.getClientAuthentication()),
                new OAuthClientConfiguration.Endpoints(uri(r.getAuthorizationEndpoint()), uri(r.getTokenEndpoint()), uri(r.getRevocationEndpoint()), uri(r.getRedirectUri())),
                strings(r.getAllowedScopes()), strings(r.getAllowedAudiences()), new OAuthClientConfiguration.TokenPolicy(
                    r.getFixedTokenTtlSeconds() == null ? null : r.getFixedTokenTtlSeconds().longValue(), r.getTokenTimeoutSeconds(), r.getMaximumResponseBytes(),
                    r.getTokenTlsBindingId(), r.getAllowPrivateNetwork(), r.getCertificateBoundAccessTokens()),
                new OAuthClientConfiguration.AuthorizationPolicy(OAuthClientConfiguration.ResponseMode.valueOf(r.getResponseMode()), r.getSupportsIssuerParameter(),
                    OAuthClientConfiguration.AudienceParameter.valueOf(r.getAudienceParameter()), r.getAssertionKeyId(),
                    json.readValue(r.getAuthorizationParameters(), new TypeReference<Map<String,String>>() { })));
        return new OAuthClientRegistration(r.getId(), new CredentialScope(r.getAppId(), r.getTenantId()), r.getCredentialId(), c,
                r.getPolicyGeneration(), r.getVersionNo(), actor(r.getCreatedByType(), r.getCreatedById(), r.getCreatedExecutionReference()), r.getCreatedAt(),
                actor(r.getUpdatedByType(), r.getUpdatedById(), r.getUpdatedExecutionReference()), r.getUpdatedAt());
    }
    OAuthConnectionEntity entity(OAuthConnection v) {
        var r = new OAuthConnectionEntity();
        r.setId(v.id()); r.setAppId(v.scope().appId()); r.setTenantId(v.scope().tenantId()); r.setCredentialId(v.credentialId()); r.setRegistrationId(v.registrationId());
        r.setConnectionCode(v.code()); r.setConsentScopes(strings(v.consentScopes())); r.setConsentAudiences(strings(v.consentAudiences())); r.setAudience(v.primaryAudience());
        r.setStatus(v.status().name()); r.setGeneration(v.generation()); r.setRefreshGrantId(v.refreshGrantId()); r.setAuthorizedTlsIdentity(v.authorizedTlsIdentity()); r.setVersionNo(v.versionNo());
        r.setCreatedByType(v.createdBy().type().name()); r.setCreatedById(v.createdBy().id()); r.setCreatedExecutionReference(v.createdBy().executionReference()); r.setCreatedAt(v.createdAt());
        r.setUpdatedByType(v.updatedBy().type().name()); r.setUpdatedById(v.updatedBy().id()); r.setUpdatedExecutionReference(v.updatedBy().executionReference()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    OAuthConnection domain(OAuthConnectionEntity r) {
        return new OAuthConnection(r.getId(), new CredentialScope(r.getAppId(), r.getTenantId()), r.getCredentialId(), r.getRegistrationId(), r.getConnectionCode(),
                strings(r.getConsentScopes()), strings(r.getConsentAudiences()), r.getAudience(), OAuthConnection.Status.valueOf(r.getStatus()), r.getGeneration(),
                r.getRefreshGrantId(), r.getAuthorizedTlsIdentity(), r.getVersionNo(), actor(r.getCreatedByType(), r.getCreatedById(), r.getCreatedExecutionReference()),
                r.getCreatedAt(), actor(r.getUpdatedByType(), r.getUpdatedById(), r.getUpdatedExecutionReference()), r.getUpdatedAt());
    }
    OAuthRefreshGrantEntity entity(OAuthRefreshGrant v) {
        var r = new OAuthRefreshGrantEntity();
        r.setId(v.id()); r.setAppId(v.scope().appId()); r.setTenantId(v.scope().tenantId()); r.setConnectionId(v.connectionId()); r.setRefreshVersion(v.refreshVersion());
        r.setGeneration(v.generation()); r.setCiphertext(v.secret() == null ? null : v.secret().ciphertext()); r.setNonce(v.secret() == null ? null : v.secret().nonce());
        r.setKeyVersion(v.secret() == null ? null : v.secret().keyVersion()); r.setConsentScopes(strings(v.consentScopes())); r.setState(v.state().name());
        r.setOperationId(v.operationId()); r.setDeadline(v.deadline()); r.setExpiresAt(v.expiresAt()); r.setVersionNo(v.versionNo()); r.setExecutionReference(v.executionReference());
        r.setCreatedAt(v.createdAt()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    OAuthRefreshGrant domain(OAuthRefreshGrantEntity r) {
        return new OAuthRefreshGrant(r.getId(), new CredentialScope(r.getAppId(), r.getTenantId()), r.getConnectionId(), r.getRefreshVersion(), r.getGeneration(),
                envelope(r.getCiphertext(), r.getNonce(), r.getKeyVersion()), strings(r.getConsentScopes()), OAuthRefreshGrant.State.valueOf(r.getState()),
                r.getOperationId(), r.getDeadline(), r.getExpiresAt(), r.getVersionNo(), r.getExecutionReference(), r.getCreatedAt(), r.getUpdatedAt());
    }
    OAuthTokenSetEntity entity(OAuthTokenSet v) {
        var r = new OAuthTokenSetEntity(); var k = v.key();
        r.setId(v.id()); r.setAppId(k.scope().appId()); r.setTenantId(k.scope().tenantId()); r.setCredentialId(k.credentialId()); r.setCredentialVersion(k.credentialVersion());
        r.setPolicyGeneration(k.policyGeneration()); r.setCacheOwner(k.owner().name()); r.setConnectionId(k.connectionId()); r.setConnectionGeneration(k.connectionGeneration());
        r.setBindingId(k.bindingId()); r.setBindingGeneration(k.bindingGeneration()); r.setRequestedScopes(strings(k.scopes())); r.setCacheKey(k.hash());
        r.setAudience(k.audience()); r.setTlsIdentity(k.tlsIdentity()); r.setTokenVersion(v.tokenVersion());
        r.setCiphertext(v.secret() == null ? null : v.secret().ciphertext()); r.setNonce(v.secret() == null ? null : v.secret().nonce()); r.setKeyVersion(v.secret() == null ? null : v.secret().keyVersion());
        r.setExpiresAt(v.expiresAt()); r.setRefreshAfter(v.refreshAfter()); r.setScopes(strings(v.scopes())); r.setState(v.state().name());
        r.setOperationId(v.operationId()); r.setExecutionReference(v.executionReference()); r.setCreatedAt(v.createdAt()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    OAuthTokenSet domain(OAuthTokenSetEntity r) {
        var key = new OAuthTokenCacheKey(new CredentialScope(r.getAppId(), r.getTenantId()), r.getCredentialId(), r.getCredentialVersion(), r.getPolicyGeneration(),
                OAuthTokenCacheKey.Owner.valueOf(r.getCacheOwner()), r.getConnectionId(), r.getConnectionGeneration(), r.getBindingId(), r.getBindingGeneration(),
                strings(r.getRequestedScopes()), r.getAudience(), r.getTlsIdentity());
        if (!key.hash().equals(r.getCacheKey())) throw new IllegalStateException("OAUTH_CACHE_IDENTITY_CORRUPT");
        return new OAuthTokenSet(r.getId(), key, r.getTokenVersion(), envelope(r.getCiphertext(), r.getNonce(), r.getKeyVersion()), r.getExpiresAt(), r.getRefreshAfter(),
                strings(r.getScopes()), OAuthTokenSet.State.valueOf(r.getState()), r.getOperationId(), r.getExecutionReference(), r.getCreatedAt(), r.getUpdatedAt());
    }
    OAuthTokenOperationEntity entity(OAuthTokenOperation v) {
        var r = new OAuthTokenOperationEntity(); var k = v.key();
        r.setId(v.id()); r.setAppId(k.scope().appId()); r.setTenantId(k.scope().tenantId()); r.setCredentialId(k.credentialId()); r.setCredentialVersion(k.credentialVersion());
        r.setPolicyGeneration(k.policyGeneration()); r.setCacheOwner(k.owner().name()); r.setConnectionId(k.connectionId()); r.setConnectionGeneration(k.connectionGeneration());
        r.setBindingId(k.bindingId()); r.setBindingGeneration(k.bindingGeneration()); r.setRequestedScopes(strings(k.scopes())); r.setCacheKey(k.hash()); r.setAudience(k.audience()); r.setTlsIdentity(k.tlsIdentity());
        r.setRegistrationId(v.registrationId()); r.setOperationKind(v.kind().name()); r.setRefreshGrantId(v.refreshGrantId()); r.setRefreshVersion(v.refreshVersion());
        r.setGeneration(v.generation()); r.setAuthorizationAttemptId(v.authorizationAttemptId()); r.setConsumerType(v.consumer() == null ? null : v.consumer().type()); r.setConsumerId(v.consumer() == null ? null : v.consumer().id());
        r.setConsumerVersion(v.consumerVersion()); r.setUsePurpose(v.usePurpose()); r.setResourceTarget(uri(v.resourceTarget())); r.setRequestedBy(v.requestedBy()); r.setRequestedExecutionReference(v.requestedExecutionReference()); r.setExecutionReference(v.executionReference());
        r.setExecutionTimeoutSeconds(v.executionTimeoutSeconds());
        r.setExecutionStartedAt(v.execution() == null ? null : v.execution().startedAt());
        r.setExecutionDeadline(v.execution() == null ? null : v.execution().deadline());
        r.setExecutionJobId(v.execution() == null ? null : v.execution().jobId());
        r.setExecutionJobAttempt(v.execution() == null ? null : v.execution().attempt());
        r.setDeadline(v.deadline()); r.setStatus(v.state().name()); r.setDispatchedAt(v.dispatchedAt()); r.setReturnedAt(v.returnedAt()); r.setResponseStatus(v.responseStatus());
        r.setReturnedCiphertext(v.returnedResponse() == null ? null : v.returnedResponse().ciphertext()); r.setReturnedNonce(v.returnedResponse() == null ? null : v.returnedResponse().nonce());
        r.setRevocationSessionId(v.revocation() == null ? null : v.revocation().sessionId());
        r.setRevocationCiphertext(v.revocation() == null ? null : v.revocation().token().ciphertext());
        r.setRevocationNonce(v.revocation() == null ? null : v.revocation().token().nonce());
        r.setRevocationKeyVersion(v.revocation() == null ? null : v.revocation().token().keyVersion());
        r.setReturnedKeyVersion(v.returnedResponse() == null ? null : v.returnedResponse().keyVersion()); r.setErrorCode(v.errorCode()); r.setVersionNo(v.versionNo()); r.setCreatedAt(v.createdAt()); r.setUpdatedAt(v.updatedAt());
        return r;
    }
    OAuthTokenOperation domain(OAuthTokenOperationEntity r) {
        var key = new OAuthTokenCacheKey(new CredentialScope(r.getAppId(), r.getTenantId()), r.getCredentialId(), r.getCredentialVersion(), r.getPolicyGeneration(),
                OAuthTokenCacheKey.Owner.valueOf(r.getCacheOwner()), r.getConnectionId(), r.getConnectionGeneration(), r.getBindingId(), r.getBindingGeneration(),
                strings(r.getRequestedScopes()), r.getAudience(), r.getTlsIdentity());
        if (!key.hash().equals(r.getCacheKey())) throw new IllegalStateException("OAUTH_CACHE_IDENTITY_CORRUPT");
        return new OAuthTokenOperation(r.getId(), key, r.getRegistrationId(), OAuthTokenOperation.Kind.valueOf(r.getOperationKind()), r.getRefreshGrantId(), r.getRefreshVersion(),
                r.getGeneration(), r.getAuthorizationAttemptId(), r.getConsumerId() == null ? null : new CredentialConsumerRef(r.getConsumerType(), r.getConsumerId()),
                r.getConsumerVersion(), r.getUsePurpose(), uri(r.getResourceTarget()), r.getRequestedBy(), r.getRequestedExecutionReference(), r.getDeadline(), OAuthTokenOperation.State.valueOf(r.getStatus()),
                r.getDispatchedAt(), r.getReturnedAt(), r.getResponseStatus(), envelope(r.getReturnedCiphertext(), r.getReturnedNonce(), r.getReturnedKeyVersion()), r.getErrorCode(), r.getVersionNo(), r.getCreatedAt(), r.getUpdatedAt(), r.getRevocationSessionId() == null ? null : new OAuthTokenOperation.Revocation(r.getRevocationSessionId(), envelope(r.getRevocationCiphertext(), r.getRevocationNonce(), r.getRevocationKeyVersion())), r.getExecutionTimeoutSeconds(), r.getExecutionStartedAt() == null ? null
                    : new io.saasforge.credential.core.oauth.model.OAuthOperationExecution(r.getExecutionJobId(), r.getExecutionJobAttempt(), r.getExecutionStartedAt(), r.getExecutionDeadline()));
    }
    private String strings(Set<String> values) { return json.writeValueAsString(values.stream().sorted().toList()); }
    private Set<String> strings(String value) { return json.readValue(value, new TypeReference<Set<String>>() { }); }
    private static URI uri(String value) { return value == null ? null : URI.create(value); }
    private static String uri(URI value) { return value == null ? null : value.toString(); }
    private static MetadataMaintenanceActor actor(String type, Long id, String execution) { return new MetadataMaintenanceActor(PrincipalType.valueOf(type), id, execution); }
    private static EncryptedCredential envelope(String ciphertext, String nonce, String version) { return ciphertext == null ? null : new EncryptedCredential(ciphertext, nonce, version); }
}
