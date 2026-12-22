package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class HttpProfileCredentialConsumer implements CredentialConsumerAuthorizationPort {
    private final HttpEndpointProfileRepository profiles;
    private final CurrentCredentialUser users;
    private final HttpCredentialExecutionAuthority executions;

    public HttpProfileCredentialConsumer(HttpEndpointProfileRepository profiles, CurrentCredentialUser users,
            HttpCredentialExecutionAuthority executions) {
        this.profiles = profiles;
        this.users = users;
        this.executions = executions;
    }

    @Override public String consumerType() { return HttpProfileCredentialService.CONSUMER_TYPE; }

    @Override public void authorizeBinding(SecurityContext context, BindCredentialCommand command) {
        users.require(context,"http-client:profile:write","credential:binding:write","credential:material:use");
        var profile = load(context,command.consumer());
        if (!HttpsOrigins.canonical(profile.baseUrl()).equals(HttpsOrigins.canonical(command.target()))) throw mismatch();
        if (HttpProfileCredentialService.TLS_PURPOSE.equals(command.purpose())) {
            if (command.scheme() != CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE) throw mismatch();
        } else if (!HttpProfileCredentialService.AUTH_PURPOSE.equals(command.purpose())
                || command.scheme() == CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE
                || command.scheme() == CredentialAuthenticationScheme.USERNAME_PASSWORD
                || command.scheme() == CredentialAuthenticationScheme.NATIVE_HMAC_SHA256
                || command.scheme().nativeTargetKind() != null) throw mismatch();
    }

    @Override public void authorizeUnbinding(SecurityContext context, CredentialBinding binding) {
        users.require(context,"http-client:profile:write","credential:binding:write");
        load(context,binding.consumer());
    }

    @Override public void authorizeUse(CredentialUseContext context, CredentialBinding binding) {
        // Persisted execution owners lock their Job/request before the Profile, as does the final dispatch fence.
        executions.authorize(context);
        var profile = load(context.securityContext(),binding.consumer());
        if (profile.status() != HttpEndpointProfileStatus.ACTIVE || profile.versionNo() != context.consumerVersion()) {
            throw new CredentialException(ErrorType.CONFLICT,"CREDENTIAL_CONSUMER_CHANGED");
        }
        if (!HttpsOrigins.canonical(profile.baseUrl()).equals(binding.targetOrigin())) throw mismatch();
        if (HttpProfileCredentialService.TLS_PURPOSE.equals(binding.purpose())) {
            if (!Objects.equals(profile.authentication().tlsBindingId(),binding.id())
                    || binding.scheme() != CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE) throw mismatch();
        } else if (!HttpProfileCredentialService.AUTH_PURPOSE.equals(binding.purpose())
                || !Objects.equals(profile.authentication().credentialBindingId(),binding.id())
                || !profile.authType().name().equals(binding.scheme().name())) throw mismatch();
    }

    private HttpEndpointProfile load(SecurityContext context, CredentialConsumerRef consumer) {
        if (!consumerType().equals(consumer.type())) throw mismatch();
        return profiles.findByIdForUpdate(context.appId(),context.tenantId(),consumer.id())
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND,"HTTP_PROFILE_NOT_FOUND"));
    }

    private static CredentialException mismatch() { return new CredentialException(ErrorType.FORBIDDEN,"CREDENTIAL_BINDING_MISMATCH"); }
}
