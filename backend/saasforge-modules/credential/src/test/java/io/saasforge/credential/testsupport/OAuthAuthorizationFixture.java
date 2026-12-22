package io.saasforge.credential.testsupport;

import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.oauth.model.OAuthCallbackParameters;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialSecurity;
import io.saasforge.credential.core.service.OAuthAuthorizationService;
import io.saasforge.credential.port.oauth.OAuthInitiatorAuthorizationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class OAuthAuthorizationFixture {
    public final OAuthTestFixture base;
    public final io.saasforge.credential.port.oauth.OAuthAttemptRepository attempts;
    private final io.saasforge.credential.port.CredentialUnitOfWork transactions;
    public final OAuthBrowserPolicy browser=new OAuthBrowserPolicy(URI.create("https://console.example"),true);
    public final OAuthAuthorizationService service;
    public final io.saasforge.credential.core.service.OAuthTokenService tokens;
    public final io.saasforge.credential.core.service.CredentialManagementService management;
    public boolean initiatorAllowed=true;
    public OAuthAuthorizationFixture() {
        this(OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read","write")),new MemoryOAuthAttemptRepository(),MemoryCredentialRepository.directTransactions());
    }
    public OAuthAuthorizationFixture(OAuthTestFixture base,io.saasforge.credential.port.oauth.OAuthAttemptRepository attempts,
            io.saasforge.credential.port.CredentialUnitOfWork transactions) {
        this.base=base; this.attempts=attempts; this.transactions=transactions;
        var registration=base.oauth.registration(base.scope,base.credentialId,false).orElseThrow();
        var c=registration.configuration();
        var endpoints=new OAuthClientConfiguration.Endpoints(c.endpoints().authorization(),c.endpoints().token(),null,browser.callbackUri(registration.id()));
        transactions.required(() -> { base.records.findForUpdate(base.scope,base.credentialId).orElseThrow(); base.oauth.updateRegistration(registration.revise(new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),
                endpoints,c.allowedScopes(),c.allowedAudiences(),c.tokenPolicy(),c.authorizationPolicy()),1,registration.updatedBy(),base.clock.instant()),registration.versionNo()); return null; });
        var initiators=new OAuthInitiatorAuthorizationPort() {
            @Override public SecurityContext authorizeStart(SecurityContext context,String origin) { browser.requireOrigin(origin); return current(context); }
            @Override public SecurityContext authorizeStatus(SecurityContext context) { return current(context); }
            @Override public SecurityContext restore(OAuthAuthorizationAttempt attempt) {
                if (!attempt.scope().equals(base.scope) || !attempt.requestedBy().equals(101L) || !attempt.sessionId().equals(901L)) throw denied();
                return current(user());
            }
            @Override public SecurityContext restoreRevocation(CredentialScope scope, Long requestedBy, Long sessionId) {
                if (!scope.equals(base.scope) || !requestedBy.equals(101L) || !sessionId.equals(901L)) throw denied();
                return current(user());
            }
            private SecurityContext current(SecurityContext context) {
                CredentialSecurity.maintainer(context,new CredentialScope(context.appId(),context.tenantId()),"credential:oauth:authorize");
                if (!initiatorAllowed) throw denied(); return context;
            }
        };
        service=new OAuthAuthorizationService(base.records,base.oauth,attempts,base.cipher,
                new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new JsonMapper()),initiators,browser,
                op -> base.queued.add(op.id()),transactions,base.ids::incrementAndGet,base.clock,base.tls);
        tokens=new io.saasforge.credential.core.service.OAuthTokenService(base.records,base.bindings,base.oauth,base.access,base.cipher,
                new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new JsonMapper()),
                new io.saasforge.credential.adapter.oauth.JacksonOAuthTokenResponseCodec(new JsonMapper()),base.endpoint,io.saasforge.credential.testsupport.TestOAuthWorkers.authority(op -> {
                    var system=SecurityContext.systemExecution(user().tenantContext(),user().appContext(),"native-test",op.nativeExecutionReference());
                    return new io.saasforge.credential.core.model.CredentialUseContext(system,op.consumer(),op.usePurpose(),op.resourceTarget(),op.requestDeadline(),op.nativeExecutionReference(),op.consumerVersion());
                }),op -> base.queued.add(op.id()),service,transactions,base.ids::incrementAndGet,base.clock,base.tls);
        management=new io.saasforge.credential.core.service.CredentialManagementService(base.records,base.cipher,
                new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new JsonMapper()),transactions,base.ids::incrementAndGet,base.clock,tokens, new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(base.clock)));
    }
    public void enableRevocationEndpoint() {
        var r=base.oauth.registration(base.scope,base.credentialId,false).orElseThrow(); var c=r.configuration();
        transactions.required(()-> { base.records.findForUpdate(base.scope,base.credentialId).orElseThrow();
            base.oauth.updateRegistration(r.revise(new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),
                new OAuthClientConfiguration.Endpoints(c.endpoints().authorization(),c.endpoints().token(),URI.create("https://issuer.example/revoke"),c.endpoints().redirect()),
                c.allowedScopes(),c.allowedAudiences(),c.tokenPolicy(),c.authorizationPolicy()),r.policyGeneration(),r.updatedBy(),base.clock.instant()),r.versionNo()); return null; });
    }
    public SecurityContext user() {
        var original=base.user();
        return new SecurityContext(original.tenantContext(),original.appContext(),original.actor(),Set.of(),
                Set.of("credential:record:*","credential:binding:write","credential:material:use","credential:oauth:authorize"),List.of(),"oauth-test").withSessionId(901L);
    }
    public OAuthAuthorizationService.Started start() { return startConnection(base.connectionId); }
    public OAuthAuthorizationService.Started startConnection(Long connectionId) {
        var connection=base.oauth.connection(base.scope,connectionId,false).orElseThrow();
        return service.start(user(),connectionId,connection.versionNo(),new OAuthAuthorizationAttempt.Request(Set.of("read"),Set.of(),null,
                OAuthClientConfiguration.ResponseMode.QUERY),"https://console.example");
    }
    public void startReadOnly() { service.start(CredentialTestContexts.readOnly(base.scope),base.connectionId,0,
            new OAuthAuthorizationAttempt.Request(Set.of("read"),Set.of(),null,OAuthClientConfiguration.ResponseMode.QUERY),"https://console.example"); }
    public void startFrom(String origin) { service.start(user(),base.connectionId,0,
            new OAuthAuthorizationAttempt.Request(Set.of("read"),Set.of(),null,OAuthClientConfiguration.ResponseMode.QUERY),origin); }
    public OAuthAuthorizationService.CallbackReceived callback(OAuthAuthorizationService.Started start) {
        var query=UriQueryParameters.singleValues(start.authorizationUri());
        var callback=OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.QUERY,
                Map.of("state",List.of(query.get("state")),"code",List.of("synthetic-code")),Map.of());
        return service.receiveCallback(base.oauth.registration(base.scope,base.credentialId,false).orElseThrow().id(),callback);
    }
    public OAuthAuthorizationAttempt attempt(Long id) { return attempts.find(base.scope,id,false).orElseThrow(); }
    public URI callbackUri() { return browser.callbackUri(base.oauth.registration(base.scope,base.credentialId,false).orElseThrow().id()); }
    public String verifier(OAuthAuthorizationAttempt attempt) {
        return new String(base.cipher.decrypt(base.scope,attempt.id(),1,"PKCE_VERIFIER",CredentialPurpose.OAUTH_PKCE_VERIFIER,attempt.proofs().verifier()),StandardCharsets.US_ASCII);
    }
    public void replaceConnection() {
        var connection=base.oauth.connection(base.scope,base.connectionId,false).orElseThrow();
        transactions.required(() -> { base.records.findForUpdate(base.scope,base.credentialId).orElseThrow(); base.oauth.updateConnection(connection.withStatus(OAuthConnection.Status.REAUTH_REQUIRED,MetadataMaintenanceActor.system("test-connection-change:1"),base.clock.instant()),connection.versionNo()); return null; });
    }
    public Long addConnection(String code) {
        Long id=base.ids.incrementAndGet();
        var registration=base.oauth.registration(base.scope,base.credentialId,false).orElseThrow();
        transactions.required(() -> { base.records.findForUpdate(base.scope,base.credentialId).orElseThrow(); base.oauth.insertConnection(new OAuthConnection(id,base.scope,base.credentialId,registration.id(),code,Set.of(),Set.of(),null,
                OAuthConnection.Status.PENDING_AUTHORIZATION,1,null,null,0,MetadataMaintenanceActor.from(user()),base.clock.instant(),MetadataMaintenanceActor.from(user()),base.clock.instant())); return null; });
        return id;
    }
    private static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN,"CREDENTIAL_PERMISSION_DENIED"); }
}
