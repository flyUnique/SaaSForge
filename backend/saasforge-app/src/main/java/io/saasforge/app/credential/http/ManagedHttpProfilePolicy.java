package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.time.Clock;
import java.util.TreeSet;

public final class ManagedHttpProfilePolicy implements HttpProfileAuthenticationPolicyPort {
    private final CredentialRepository credentials;
    private final CredentialBindingRepository bindings;
    private final CurrentCredentialUser users;
    private final Clock clock;

    public ManagedHttpProfilePolicy(CredentialRepository credentials, CredentialBindingRepository bindings,
            CurrentCredentialUser users, Clock clock) {
        this.credentials = credentials;
        this.bindings = bindings;
        this.users = users;
        this.clock = clock;
    }

    @Override public void lockCredentialOwners(SecurityContext context, HttpAuthenticationBinding previous, HttpAuthenticationBinding requested) {
        var scope = new CredentialScope(context.appId(), context.tenantId());
        var bindingIds = new TreeSet<Long>();
        for (var group : java.util.List.of(previous, requested)) {
            if (group.credentialBindingId() != null) bindingIds.add(group.credentialBindingId());
            if (group.tlsBindingId() != null) bindingIds.add(group.tlsBindingId());
        }
        var ownerIds = new TreeSet<Long>();
        for (Long id : bindingIds) ownerIds.add(require(scope, id).credentialId());
        for (Long id : ownerIds) credentials.findForUpdate(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        for (Long id : bindingIds) bindings.findForUpdate(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
    }

    @Override public void validateBindings(SecurityContext context, Long profileId, URI baseUrl, HttpAuthType type,
            HttpAuthenticationBinding authentication) {
        authentication.validateFor(type);
        users.require(context, "http-client:profile:write");
        var scope = new CredentialScope(context.appId(), context.tenantId());
        if (authentication.credentialBindingId() != null) {
            users.require(context, "credential:material:use");
            validate(scope, profileId, baseUrl, require(scope, authentication.credentialBindingId()),
                    HttpProfileCredentialService.AUTH_PURPOSE, CredentialAuthenticationScheme.valueOf(type.name()));
        }
        if (authentication.tlsBindingId() != null) {
            users.require(context, "credential:material:use");
            validate(scope, profileId, baseUrl, require(scope, authentication.tlsBindingId()),
                    HttpProfileCredentialService.TLS_PURPOSE, CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE);
        }
    }

    private void validate(CredentialScope scope, Long profileId, URI target, CredentialBinding binding,
            String purpose, CredentialAuthenticationScheme scheme) {
        if (binding.status() != CredentialBinding.Status.ACTIVE || !binding.consumer().equals(new CredentialConsumerRef(
                HttpProfileCredentialService.CONSUMER_TYPE, profileId)) || !binding.purpose().equals(purpose)
                || !binding.targetOrigin().equals(HttpsOrigins.canonical(target)) || binding.scheme() != scheme) throw mismatch();
        var root = credentials.find(scope, binding.credentialId())
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        if (root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !root.expiresAt().isAfter(clock.instant())) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_INACTIVE");
        }
        if (root.kind() != scheme.kind() || root.policyGeneration() != binding.policyGeneration()) throw mismatch();
    }

    private CredentialBinding require(CredentialScope scope, Long id) {
        return bindings.find(scope, id).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
    }
    private static CredentialException mismatch() {
        return new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_BINDING_MISMATCH");
    }
}
