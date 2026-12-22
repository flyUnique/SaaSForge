package io.saasforge.credential.core.oauth.model;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;

public record OAuthTokenCacheKey(CredentialScope scope, Long credentialId, long credentialVersion, long policyGeneration,
        Owner owner, Long connectionId, Long connectionGeneration, Long bindingId, Long bindingGeneration,
        Set<String> scopes, String audience, String tlsIdentity) {
    public enum Owner { BINDING, CONNECTION_SEED }

    public OAuthTokenCacheKey {
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        CredentialValues.positiveVersion(credentialVersion);
        CredentialValues.positiveVersion(policyGeneration);
        Objects.requireNonNull(owner);
        if ((connectionId == null) != (connectionGeneration == null)) throw invalid();
        if (connectionId != null) {
            CredentialValues.id(connectionId);
            CredentialValues.positiveVersion(connectionGeneration);
        }
        if (owner == Owner.BINDING) {
            CredentialValues.id(bindingId);
            if (bindingGeneration == null) throw invalid();
            CredentialValues.positiveVersion(bindingGeneration);
        } else if (connectionId == null || bindingId != null || bindingGeneration != null) throw invalid();
        scopes = OAuthScopes.validated(scopes);
        if (audience != null) CredentialValues.headerSecret(CredentialValues.text(audience,512));
        if (tlsIdentity != null && !tlsIdentity.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid();
    }

    public String hash() {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                text(output,"credential-oauth-cache:v1");
                output.writeLong(scope.appId());
                output.writeLong(scope.tenantId());
                output.writeLong(credentialId);
                output.writeLong(credentialVersion);
                output.writeLong(policyGeneration);
                text(output,owner.name());
                number(output,connectionId);
                number(output,connectionGeneration);
                number(output,bindingId);
                number(output,bindingGeneration);
                output.writeInt(scopes.size());
                for (String value : scopes.stream().sorted().toList()) text(output,value);
                text(output,audience);
                text(output,tlsIdentity);
            }
            return Sha256Digests.bytes(bytes.toByteArray());
        } catch (IOException impossible) {
            throw new IllegalStateException("OAUTH_CACHE_KEY_UNAVAILABLE");
        }
    }

    private static void text(DataOutputStream output,String value) throws IOException {
        output.writeBoolean(value != null);
        if (value == null) return;
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
    private static void number(DataOutputStream output,Long value) throws IOException {
        output.writeBoolean(value != null);
        if (value != null) output.writeLong(value);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OAUTH_CACHE_IDENTITY_INVALID"); }
}
