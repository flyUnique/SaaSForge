package io.saasforge.app.credential.web;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Only a registered client's exact Token/revocation origin can own these certificate uses. */
public final class OAuthTlsCredentialConsumer implements CredentialConsumerAuthorizationPort {
    private final CurrentCredentialUser users;
    private final OAuthRepository oauth;
    private final CredentialRepository records;
    public OAuthTlsCredentialConsumer(CurrentCredentialUser users,OAuthRepository oauth,CredentialRepository records){this.users=users;this.oauth=oauth;this.records=records;}
    @Override public String consumerType(){return "OAUTH_CLIENT_REGISTRATION";}
    @Override public void authorizeBinding(SecurityContext context,BindCredentialCommand command){
        users.require(context,"credential:record:write","credential:binding:write","credential:material:use");
        if(!command.scope().equals(new CredentialScope(context.appId(),context.tenantId())) || !command.consumer().type().equals(consumerType())
                || command.scheme()!=CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE || command.oauthConnectionId()!=null
                || !command.allowedScopes().isEmpty() || command.audience()!=null)throw denied();
        var registration=oauth.registrationById(command.scope(),command.consumer().id(),true).orElseThrow(OAuthTlsCredentialConsumer::denied);
        var root=records.find(command.scope(),registration.credentialId()).orElseThrow(OAuthTlsCredentialConsumer::denied);
        if(root.status()!=CredentialStatus.ACTIVE || root.policyGeneration()!=registration.policyGeneration())throw denied();
        var target=switch(command.purpose()){
            case "OAUTH_TOKEN_TLS"->registration.configuration().endpoints().token();
            case "OAUTH_REVOCATION_TLS"->registration.configuration().endpoints().revocation();
            default->throw denied();
        };
        if(target==null || !Objects.equals(HttpsOrigins.canonical(target),HttpsOrigins.canonical(command.target())))throw denied();
    }
    @Override public void authorizeUnbinding(SecurityContext context,CredentialBinding binding){
        users.require(context,"credential:record:write","credential:binding:write");
        if(!binding.scope().equals(new CredentialScope(context.appId(),context.tenantId())) || !binding.consumer().type().equals(consumerType())
                || oauth.registrationById(binding.scope(),binding.consumer().id(),true).isEmpty())throw denied();
    }
    @Override public void authorizeUse(CredentialUseContext context,CredentialBinding binding){
        // OAuthTlsSupport owns the native operation/family fence and revalidates these bindings in its bundle.
        throw denied();
    }
    private static CredentialException denied(){return new CredentialException(ErrorType.FORBIDDEN,"OAUTH_TLS_BINDING_MISMATCH");}
}
