package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Public policy/connection maintenance. Secret material stays in the credential aggregate. */
public final class OAuthManagementService {
    private final CredentialRepository records;
    private final OAuthRepository oauth;
    private final OAuthTokenService tokens;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final io.saasforge.credential.port.CredentialBindingRepository bindings;
    public OAuthManagementService(CredentialRepository records, OAuthRepository oauth, OAuthTokenService tokens,
            CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock) {
        this(records,oauth,tokens,transactions,ids,clock,null);
    }
    public OAuthManagementService(CredentialRepository records,OAuthRepository oauth,OAuthTokenService tokens,
            CredentialUnitOfWork transactions,Supplier<Long> ids,Clock clock,
            io.saasforge.credential.port.CredentialBindingRepository bindings) {
        this.bindings=bindings;
        this.records=Objects.requireNonNull(records); this.oauth=Objects.requireNonNull(oauth); this.tokens=Objects.requireNonNull(tokens);
        this.transactions=Objects.requireNonNull(transactions); this.ids=Objects.requireNonNull(ids); this.clock=Objects.requireNonNull(clock);
    }
    public OAuthClientRegistration saveRegistration(SecurityContext context, CredentialScope scope, Long credentialId,
            long expectedCredentialVersion, long expectedRegistrationVersion, OAuthClientConfiguration configuration) {
        return saveRegistration(context,scope,credentialId,expectedCredentialVersion,expectedRegistrationVersion,id->configuration);
    }
    public OAuthClientRegistration saveRegistration(SecurityContext context, CredentialScope scope, Long credentialId,
            long expectedCredentialVersion, long expectedRegistrationVersion,
            java.util.function.Function<Long,OAuthClientConfiguration> configurationFactory) {
        var actor=CredentialSecurity.maintainer(context,scope,"credential:record:write");
        Objects.requireNonNull(configurationFactory);
        var registrationSnapshot=oauth.registration(scope,credentialId,false).orElse(null);
        Long registrationId=registrationSnapshot==null?ids.get():registrationSnapshot.id();
        var configuration=Objects.requireNonNull(configurationFactory.apply(registrationId));
        if(configuration.tokenPolicy().allowPrivateNetwork()) CredentialSecurity.maintainer(context,scope,"credential:oauth:private-network");
        return transactions.required(()->{
            lockPolicyRoots(scope,credentialId,registrationSnapshot,configuration);
            var root=root(scope,credentialId);
            if(root.versionNo()!=expectedCredentialVersion) throw failure("CREDENTIAL_CAS_CONFLICT");
            if(oauth.hasActiveOperation(scope,credentialId,null)) throw failure("OAUTH_OPERATION_BUSY");
            var old=oauth.registration(scope,credentialId,true).orElse(null);
            if(old!=null && !old.id().equals(registrationId) || old==null && registrationSnapshot!=null) throw failure("OAUTH_CAS_CONFLICT");
            validateTls(scope,registrationId,configuration);
            var facts=records.version(scope,credentialId,root.currentVersion()).orElseThrow(()->failure("CREDENTIAL_SECRET_UNAVAILABLE")).materialFacts();
            if(facts.clientAuthentication()!=configuration.clientAuthentication()) throw failure("OAUTH_CLIENT_MATERIAL_MISMATCH");
            if(old==null && expectedRegistrationVersion!=0 || old!=null && old.versionNo()!=expectedRegistrationVersion) throw failure("OAUTH_CAS_CONFLICT");
            if(old!=null && old.configuration().equals(configuration)) return old;
            var now=clock.instant();
            if(old==null) {
                var created=new OAuthClientRegistration(registrationId,scope,credentialId,configuration,root.policyGeneration(),0,actor,now,actor,now);
                oauth.insertRegistration(created); return created;
            }
            var updated=new CredentialRecord(root.id(),scope,root.code(),root.name(),root.kind(),root.status(),root.currentVersion(),
                    Math.addExact(root.policyGeneration(),1),Math.addExact(root.versionNo(),1),root.expiresAt(),root.createdBy(),root.createdAt(),actor,now);
            if(!records.update(updated,root.versionNo(),new CredentialAction(ids.get(),scope,root.id(),CredentialActionType.POLICY_CHANGE,
                    root.currentVersion(),root.currentVersion(),actor,now))) throw failure("CREDENTIAL_CAS_CONFLICT");
            var revised=old.revise(configuration,updated.policyGeneration(),actor,now);
            if(!oauth.updateRegistration(revised,old.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            String source="oauth-policy:"+old.id()+":"+revised.versionNo();
            tokens.afterChange(root,updated,source);
            for(var snapshot:oauth.connections(scope,credentialId)) {
                var connection=oauth.connection(scope,snapshot.id(),true).orElseThrow();
                if(connection.status()==OAuthConnection.Status.REVOKED) continue;
                if(!oauth.updateConnection(connection.withStatus(OAuthConnection.Status.REAUTH_REQUIRED,actor,now),connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
                var grant=oauth.grant(scope,connection.id(),true).orElse(null);
                if(grant!=null && !oauth.updateGrant(grant.invalidate(OAuthRefreshGrant.State.REAUTH_REQUIRED,source,now),grant.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            }
            return revised;
        });
    }
    public OAuthConnection createConnection(SecurityContext context,CredentialScope scope,Long credentialId,String code,
            Set<String> scopes,Set<String> audiences,String primaryAudience) {
        var actor=CredentialSecurity.maintainer(context,scope,"credential:record:write");
        return transactions.required(()->{
            var root=root(scope,credentialId);
            var registration=oauth.registration(scope,root.id(),true).orElseThrow(()->failure("OAUTH_REGISTRATION_REQUIRED"));
            var config=registration.configuration();
            if(config.grantType()!=OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE) throw failure("OAUTH_CONNECTION_NOT_SUPPORTED");
            if(!config.allowedScopes().containsAll(scopes) || !config.allowedAudiences().containsAll(audiences)) throw failure("OAUTH_SCOPE_DENIED");
            if(oauth.connections(scope,credentialId).stream().anyMatch(connection->connection.code().equals(code))) throw failure("OAUTH_CONNECTION_CODE_EXISTS");
            var now=clock.instant();
            var connection=new OAuthConnection(ids.get(),scope,credentialId,registration.id(),code,scopes,audiences,primaryAudience,
                    OAuthConnection.Status.PENDING_AUTHORIZATION,1,null,null,0,actor,now,actor,now);
            oauth.insertConnection(connection); return connection;
        });
    }
    private void lockPolicyRoots(CredentialScope scope,Long credentialId,OAuthClientRegistration previous,OAuthClientConfiguration next) {
        var roots=new java.util.ArrayList<Long>();roots.add(credentialId);
        var references=new java.util.ArrayList<Long>();
        if(previous!=null && previous.configuration().tokenPolicy().tlsBindingId()!=null)references.add(previous.configuration().tokenPolicy().tlsBindingId());
        if(next.tokenPolicy().tlsBindingId()!=null)references.add(next.tokenPolicy().tlsBindingId());
        if(!references.isEmpty() && bindings==null)throw failure("OAUTH_TLS_BINDING_MISMATCH");
        for(Long id:references){var binding=bindings.find(scope,id).orElseThrow(()->failure("OAUTH_TLS_BINDING_MISMATCH"));roots.add(binding.credentialId());}
        roots.stream().distinct().sorted().forEach(id->records.findForUpdate(scope,id).orElseThrow(()->failure("CREDENTIAL_NOT_FOUND")));
        references.stream().distinct().sorted().forEach(id->bindings.findForUpdate(scope,id).orElseThrow(()->failure("OAUTH_TLS_BINDING_MISMATCH")));
    }
    private void validateTls(CredentialScope scope,Long registrationId,OAuthClientConfiguration configuration) {
        Long id=configuration.tokenPolicy().tlsBindingId();if(id==null)return;
        var b=bindings.find(scope,id).orElseThrow(()->failure("OAUTH_TLS_BINDING_MISMATCH"));
        var r=records.find(scope,b.credentialId()).orElseThrow(()->failure("OAUTH_TLS_BINDING_MISMATCH"));
        if(b.scoped() || !b.consumer().type().equals("OAUTH_CLIENT_REGISTRATION") || !b.consumer().id().equals(registrationId)
                || !b.purpose().equals("OAUTH_TOKEN_TLS") || b.scheme()!=io.saasforge.credential.core.model.CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE
                || b.status()!=io.saasforge.credential.core.model.CredentialBinding.Status.ACTIVE || r.kind()!=CredentialKind.CLIENT_CERTIFICATE
                || r.status()!=CredentialStatus.ACTIVE || r.expiresAt()!=null&&!clock.instant().isBefore(r.expiresAt())
                || b.policyGeneration()!=r.policyGeneration() || !b.targetOrigin().equals(io.saasforge.common.http.HttpsOrigins.canonical(configuration.endpoints().token())))throw failure("OAUTH_TLS_BINDING_MISMATCH");
    }
    private CredentialRecord root(CredentialScope scope,Long id) {
        var root=records.findForUpdate(scope,id).orElseThrow(()->new CredentialException(ErrorType.NOT_FOUND,"CREDENTIAL_NOT_FOUND"));
        if(root.kind()!=CredentialKind.OAUTH2_CLIENT || root.status()!=CredentialStatus.ACTIVE) throw failure("OAUTH_CLIENT_UNAVAILABLE");
        return root;
    }
    private static CredentialException failure(String code) { return new CredentialException(ErrorType.CONFLICT,code); }
}
