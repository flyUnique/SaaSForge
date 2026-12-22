package io.saasforge.credential.testsupport;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.oauth.JacksonOAuthTokenResponseCodec;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthTokenLease;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

public final class OAuthTestFixture {
    public final CredentialScope scope = new CredentialScope(10L,20L);
    public final MutableClock clock = new MutableClock();
    public boolean workerRunning = true;
    public final Endpoint endpoint = new Endpoint();
    public final List<Long> queued = new ArrayList<>();
    public final io.saasforge.credential.port.CredentialRepository records;
    public final io.saasforge.credential.port.CredentialBindingRepository bindings;
    public final io.saasforge.credential.port.oauth.OAuthRepository oauth;
    public final KeyringCredentialCipher cipher = new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1");
    public final AtomicLong ids = new AtomicLong(1000);
    public final CredentialManagementService management;
    public final CredentialAccessService access;
    public final OAuthTokenService tokens;
    public final io.saasforge.credential.core.service.OAuthTlsSupport tls;
    public final CredentialBinding binding;
    public final CredentialBindingService bindingService;
    public final Long credentialId;
    public final Long connectionId;

    public static OAuthTestFixture clientCredentials(Set<String> scopes,Long fixedTtl) { return new OAuthTestFixture(false,scopes,scopes,fixedTtl); }
    public static OAuthTestFixture authorizationCode(Set<String> scopes,Set<String> consent) { return new OAuthTestFixture(true,scopes,consent,null); }
    private OAuthTestFixture(boolean code,Set<String> scopes,Set<String> consent,Long fixedTtl) {
        this(code, scopes, consent, fixedTtl, new MemoryCredentialRepository(), new MemoryCredentialBindingRepository(),
                new MemoryOAuthRepository(), MemoryCredentialRepository.directTransactions());
    }
    public static OAuthTestFixture authorizationCode(io.saasforge.credential.port.CredentialRepository records,
            io.saasforge.credential.port.CredentialBindingRepository bindings,io.saasforge.credential.port.oauth.OAuthRepository oauth,
            io.saasforge.credential.port.CredentialUnitOfWork uow,Set<String> scopes,Set<String> consent) {
        return new OAuthTestFixture(true,scopes,consent,null,records,bindings,oauth,uow);
    }
    private OAuthTestFixture(boolean code,Set<String> scopes,Set<String> consent,Long fixedTtl,
            io.saasforge.credential.port.CredentialRepository records,io.saasforge.credential.port.CredentialBindingRepository bindings,
            io.saasforge.credential.port.oauth.OAuthRepository oauth,io.saasforge.credential.port.CredentialUnitOfWork uow) {
        this.records=records; this.bindings=bindings; this.oauth=oauth;
        var codec = new CredentialMaterialCodec(new JsonMapper());
        var consumers = new RegisteredCredentialConsumers(List.of(new CredentialConsumerAuthorizationPort() {
            @Override public String consumerType() { return "TEST_RESOURCE"; }
            @Override public void authorizeBinding(SecurityContext context,BindCredentialCommand command) { }
            @Override public void authorizeUnbinding(SecurityContext context,CredentialBinding value) { }
            @Override public void authorizeUse(CredentialUseContext context,CredentialBinding value) { }
        }));
        access = new CredentialAccessService(records,bindings,consumers,cipher,codec,uow,ids::incrementAndGet,clock);
        tls = new io.saasforge.credential.core.service.OAuthTlsSupport(records,bindings,oauth,cipher,codec,new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clock),uow,ids::incrementAndGet,clock);
        tokens = new OAuthTokenService(records,bindings,oauth,access,cipher,codec,new JacksonOAuthTokenResponseCodec(new JsonMapper()),
                endpoint,TestOAuthWorkers.authority(operation -> new CredentialUseContext(SecurityContext.systemExecution(user().tenantContext(),user().appContext(),
                    "native-test",operation.nativeExecutionReference()),operation.consumer(),operation.usePurpose(),operation.resourceTarget(),
                    operation.requestDeadline(),operation.nativeExecutionReference(),operation.consumerVersion()), () -> workerRunning),operation -> queued.add(operation.id()),new io.saasforge.credential.adapter.oauth.UnavailableOAuthAuthorizationOperations(),uow,ids::incrementAndGet,clock,tls);
        management = new CredentialManagementService(records,cipher,codec,uow,ids::incrementAndGet,clock,tokens, new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clock)));
        CredentialRecord root = management.create(user(),new CreateCredentialCommand(scope,"client","Client",client("client-initial"),null));
        credentialId = root.id();
        var configuration = new OAuthClientConfiguration(URI.create("https://issuer.example"),"client-id",
                code ? OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE : OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS,
                CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,
                new OAuthClientConfiguration.Endpoints(code ? URI.create("https://issuer.example/authorize") : null,
                    URI.create("https://issuer.example/token"),null,code ? URI.create("https://console.example/callback") : null),
                consent,Set.of(),new OAuthClientConfiguration.TokenPolicy(fixedTtl,10,65536,null,false,false),
                new OAuthClientConfiguration.AuthorizationPolicy(OAuthClientConfiguration.ResponseMode.QUERY,false,
                    OAuthClientConfiguration.AudienceParameter.NONE,null,Map.of()));
        Long registration = ids.incrementAndGet();
        uow.required(() -> { oauth.insertRegistration(new OAuthClientRegistration(registration,scope,root.id(),configuration,1,0,
                MetadataMaintenanceActor.from(user()),clock.instant(),MetadataMaintenanceActor.from(user()),clock.instant())); return null; });
        connectionId = code ? ids.incrementAndGet() : null;
        if (code) {
            Long grantId = ids.incrementAndGet();
            uow.required(() -> { oauth.insertConnection(new OAuthConnection(connectionId,scope,root.id(),registration,"connection",consent,Set.of(),null,
                    OAuthConnection.Status.READY,1,grantId,null,0,MetadataMaintenanceActor.from(user()),clock.instant(),
                    MetadataMaintenanceActor.from(user()),clock.instant()));
            oauth.insertGrant(new OAuthRefreshGrant(grantId,scope,connectionId,1,1,cipher.encrypt(scope,grantId,1,"REFRESH_TOKEN",
                    CredentialPurpose.OAUTH_REFRESH_TOKEN,"refresh-initial".getBytes(StandardCharsets.UTF_8)),consent,
                    OAuthRefreshGrant.State.READY,null,null,null,0,"authorization:test",clock.instant(),clock.instant())); return null; });
        }
        bindingService = new CredentialBindingService(records,bindings,consumers,uow,ids::incrementAndGet,clock,tokens);
        binding = bindingService.bind(user(),
                new BindCredentialCommand(scope,root.id(),new CredentialConsumerRef("TEST_RESOURCE",42L),"AUTHENTICATION",
                URI.create("https://resource.example/api"),code ? CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE
                    : CredentialAuthenticationScheme.OAUTH2_CLIENT_CREDENTIALS,connectionId,scopes,null));
    }
    public SecurityContext user() { return CredentialTestContexts.user(scope); }
    public CredentialUseContext use() { return new CredentialUseContext(user(),binding.consumer(),binding.purpose(),
            URI.create("https://resource.example/api"),clock.instant().plusSeconds(30),"request:test",0); }
    public OAuthTokenLease acquire() { return acquire(use(), binding.id()); }
    /** Unit protocol fixture: simulate the separately managed Worker, not a caller-side production dispatch. */
    public OAuthTokenLease acquire(CredentialUseContext use, Long bindingId) {
        Long operation;
        try { operation = tokens.prepareOperation(use, bindingId); }
        catch (io.saasforge.credential.core.service.CredentialException notRequired) {
            if (!"OAUTH_OPERATION_NOT_REQUIRED".equals(notRequired.getMessage())) throw notRequired;
            return tokens.acquire(use, bindingId);
        }
        dispatchAndRecord(operation);
        tokens.publish(scope, operation);
        return tokens.acquire(use, bindingId);
    }
    public Long prepare() { return tokens.prepareOperation(use(),binding.id()); }
    public void dispatchAndRecord(Long id) { tokens.dispatchAndRecord(scope, id, id, 1); }
    public void recoverAll() { oauth.operations(scope,credentialId).forEach(op -> tokens.recover(scope,op.id())); }
    public List<String> operationStates() { return oauth.operations(scope,credentialId).stream().map(v -> v.state().name()).toList(); }
    public long returnedResponseCopies() { return oauth.operations(scope,credentialId).stream().filter(v -> v.returnedResponse() != null).count(); }
    public long availableTokens() { return oauth.tokens(scope,credentialId).stream().filter(v -> v.state() == OAuthTokenSet.State.AVAILABLE).count(); }
    public String connectionState() { return oauth.connection(scope,connectionId,false).orElseThrow().status().name(); }
    public long refreshVersion() { return oauth.grant(scope,connectionId,false).orElseThrow().refreshVersion(); }
    public Set<String> consentScopes() { return oauth.grant(scope,connectionId,false).orElseThrow().consentScopes(); }
    public String currentRefreshToken() {
        var grant = oauth.grant(scope,connectionId,false).orElseThrow();
        return grant.secret() == null ? null : new String(cipher.decrypt(scope,grant.id(),grant.refreshVersion(),"REFRESH_TOKEN",
                CredentialPurpose.OAUTH_REFRESH_TOKEN,grant.secret()),StandardCharsets.UTF_8);
    }
    public void rotateClientSecret(String value) {
        var root = records.find(scope,credentialId).orElseThrow();
        management.rotate(user(),new RotateCredentialCommand(scope,credentialId,root.versionNo(),client(value),null));
    }
    private static CredentialMaterial.OAuth2Client client(String secret) {
        return new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,secret,null);
    }
    public static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-11-06T00:00:00Z");
        public void advance(long seconds) { now = now.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
    public static final class Endpoint implements OAuthTokenEndpointPort {
        private final ArrayDeque<Object> results = new ArrayDeque<>();
        private final List<String> refreshTokens = new ArrayList<>();
        private int calls;
        private String secret;
        private String code;
        private String verifier;
        private String revocationToken;
        private javax.net.ssl.SSLContext tlsContext;
        public Runnable beforePrepare = () -> { };
        public Runnable beforeReturn = () -> { };
        public void success(String access,String refresh,Integer expiry,Set<String> scopes) {
            var json = new JsonMapper().createObjectNode().put("access_token",access).put("token_type","Bearer");
            if (refresh != null) json.put("refresh_token",refresh);
            if (expiry != null) json.put("expires_in",expiry);
            if (scopes != null) json.put("scope",String.join(" ",scopes));
            results.add(new Response(200,new JsonMapper().writeValueAsBytes(json)));
        }
        public void raw(int status,String body) { results.add(new Response(status,body.getBytes(StandardCharsets.UTF_8))); }
        public String lastRevocationToken() { return revocationToken; }
        public void unknown() { results.add(new Failure(false)); }
        public void error(String code) { results.add(new Response(400,("{\"error\":\""+code+"\"}").getBytes(StandardCharsets.UTF_8))); }
        public void notSent() { results.add(new Failure(true)); }
        @Override public Prepared prepare(Request request) {
            beforePrepare.run();
            return new Prepared() {
                @Override public Response send() {
                    if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw new AssertionError("network transaction");
                    calls++;
                    tlsContext = request.tlsContext();
                    secret = request.client().clientSecret();
                    code = request.authorizationCode();
                    verifier = request.verifier();
                    revocationToken = request.revocationToken();
                    if (request.refreshToken() != null) refreshTokens.add(request.refreshToken());
                    beforeReturn.run();
                    Object next = results.remove();
                    if (next instanceof Failure failure) throw failure;
                    return (Response) next;
                }
                @Override public void close() { }
            };
        }
        public javax.net.ssl.SSLContext tlsContext() { return tlsContext; }
        public int calls() { return calls; }
        public List<String> sentRefreshTokens() { return List.copyOf(refreshTokens); }
        public String lastClientSecret() { return secret; }
        public String lastCode() { return code; }
        public String lastVerifier() { return verifier; }
    }
}
