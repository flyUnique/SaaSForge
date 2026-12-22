package io.saasforge.app.credential.http;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.UnsignedHttpRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CredentialHttpAuthenticationTest {
    private final CredentialAccessService access = mock(CredentialAccessService.class);
    private final CredentialMaterialLease lease = mock(CredentialMaterialLease.class);
    private final CredentialUsePermit permit = mock(CredentialUsePermit.class);
    private final SecurityContext system = SecurityContext.systemExecution(
            new TenantContext(20L, "tenant", "ORGANIZATION", "Tenant", 20L),
            new AppContext(10L, "app", "Application", 0L), "trace", "async-job:41");
    private final HttpCallContext context = new HttpCallContext(system, "async-job:41");
    private static final Instant NOW=Instant.parse("2026-11-06T00:00:00Z");
    private final Instant deadline = NOW.plusSeconds(30);
    private final io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory tls=mock(io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory.class);
    private final io.saasforge.credential.port.CredentialUnitOfWork transactions=mock(io.saasforge.credential.port.CredentialUnitOfWork.class);
    private final io.saasforge.credential.core.service.OAuthTokenService tokens=mock(io.saasforge.credential.core.service.OAuthTokenService.class);
    private final java.time.Clock clock=java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC);
    private final ManagedHttpAuthentication authentication = managed(tokens);
    private ManagedHttpAuthentication managed(io.saasforge.credential.core.service.OAuthTokenService service) {
        return new ManagedHttpAuthentication(access,service,tls,new io.saasforge.credential.adapter.signing.HttpMessageSignature(clock,()->"synthetic-signature-nonce"),
                new io.saasforge.credential.adapter.signing.AwsSigV4(clock),transactions);
    }

    @Test
    void basicEncodingPreservesTheActualUsernameAndPasswordAndHoldsThePermitUntilDispatch() {
        material(CredentialAuthenticationScheme.BASIC, new CredentialMaterial.UsernamePassword(" 用户", "pass: word "));
        var profile = profile(HttpAuthType.BASIC, HttpAuthOptions.empty());
        try (var prepared = authentication.prepare(context, profile, unsigned(profile), deadline)) {
            String encoded = Base64.getEncoder().encodeToString(" 用户:pass: word ".getBytes(StandardCharsets.UTF_8));
            assertThat(prepared.headers()).containsEntry("Authorization", "Basic " + encoded);
            verifyNoInteractions(permit);
            prepared.admitDispatch();
            verify(permit).consume();
        }
        verify(lease).close();
        var captured = ArgumentCaptor.forClass(CredentialUseContext.class);
        verify(access).openMaterial(captured.capture(), eq(7L));
        assertThat(captured.getValue().securityContext()).isSameAs(system);
        assertThat(captured.getValue().consumer().id()).isEqualTo(3L);
        assertThat(captured.getValue().deadline()).isEqualTo(deadline);
    }

    @Test
    void bearerAndCustomApiHeaderUseTypedMaterialAndCloseAfterUse() {
        material(CredentialAuthenticationScheme.BEARER, new CredentialMaterial.BearerToken("sentinel-token", null));
        var bearer = profile(HttpAuthType.BEARER, HttpAuthOptions.empty());
        try (var prepared = authentication.prepare(context, bearer, unsigned(bearer), deadline)) {
            assertThat(prepared.headers()).containsExactlyEntriesOf(Map.of("Authorization", "Bearer sentinel-token"));
            assertThat(prepared.toString()).doesNotContain("sentinel-token");
        }
        material(CredentialAuthenticationScheme.API_KEY, new CredentialMaterial.ApiKey("sentinel-key"));
        var api = profile(HttpAuthType.API_KEY, new HttpAuthOptions("X-Partner-Secret", null, List.of(), null, null));
        try (var prepared = authentication.prepare(context, api, unsigned(api), deadline)) {
            assertThat(prepared.headers()).containsExactlyEntriesOf(Map.of("X-Partner-Secret", "sentinel-key"));
        }
    }

    @Test
    void incompatibleMaterialAndColonInBasicUsernameFailBeforeSendAndReleaseTheLease() {
        material(CredentialAuthenticationScheme.BASIC, new CredentialMaterial.UsernamePassword("bad:user", "sentinel-password"));
        var profile = profile(HttpAuthType.BASIC, HttpAuthOptions.empty());
        assertThatThrownBy(() -> authentication.prepare(context, profile, unsigned(profile), deadline))
                .isInstanceOf(HttpCallException.class).hasMessage("HTTP_CREDENTIAL_UNAVAILABLE");
        verify(lease).close();
        verifyNoInteractions(permit);
    }

    @Test
    void noneNeverRequestsCredentialMaterial() {
        var profile = HttpEndpointProfile.create(3L, 10L, 20L, "none", "None", URI.create("https://example.com"),
                List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.NONE, null, Duration.ofSeconds(30), Instant.EPOCH, 8L);
        try (var prepared = authentication.prepare(context, profile, unsigned(profile), deadline)) {
            assertThat(prepared.headers()).isEmpty();
            prepared.admitDispatch();
        }
        verifyNoInteractions(access);
    }


    @Test
    void oauthHoldsOneBusinessPermitInvalidatesOnlyOn401AndNeverReplaysTheBusinessRequest() {
        var tokens=mock(io.saasforge.credential.core.service.OAuthTokenService.class);
        var token=mock(io.saasforge.credential.core.service.OAuthTokenLease.class);
        when(token.token()).thenReturn("managed-access"); when(token.permit()).thenReturn(permit);
        when(tokens.acquire(any(),eq(7L))).thenReturn(token);
        var oauth=managed(tokens);
        var profile=profile(HttpAuthType.OAUTH2_CLIENT_CREDENTIALS,HttpAuthOptions.empty());
        try(var prepared=oauth.prepare(context,profile,unsigned(profile),deadline)) {
            assertThat(prepared.headers()).containsExactlyEntriesOf(Map.of("Authorization","Bearer managed-access"));
            prepared.admitDispatch();
            prepared.responseReceived(401);
            verify(token).invalidate();
        }
        verify(token).close(); verify(permit).consume(); verify(tokens).acquire(any(),eq(7L));
        verifyNoInteractions(access);
    }
    @Test void tlsAndPrimaryAuthenticationConsumeExactlyOneAtomicBundlePermit() throws Exception {
        var bundle=composite(CredentialAuthenticationScheme.BASIC,new CredentialMaterial.UsernamePassword("user","secret"));
        var ssl=javax.net.ssl.SSLContext.getDefault();
        var profile=HttpEndpointProfile.create(3L,10L,20L,"partner","Partner",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.BASIC,
                new HttpAuthenticationBinding(7L,9L,HttpAuthOptions.empty()),Duration.ofSeconds(30),Instant.EPOCH,8L);
        try(var prepared=authentication.prepare(context,profile,unsigned(profile),deadline)) {
            assertThat(prepared.tlsContext()).isSameAs(ssl);assertThat(prepared.headers()).containsKey("Authorization");prepared.admitDispatch();verify(permit).consume();
        }
        verify(bundle).close();verifyNoInteractions(lease);
        @SuppressWarnings("unchecked") var captured=ArgumentCaptor.forClass((Class<List<CredentialAccessService.MaterialRequest>>)(Class<?>)List.class);
        verify(access).openMaterials(captured.capture());
        assertThat(captured.getValue()).extracting(request->request.context().purpose()).containsExactly(HttpProfileCredentialService.AUTH_PURPOSE,HttpProfileCredentialService.TLS_PURPOSE);
        assertThat(captured.getValue()).allSatisfy(request->assertThat(request.context().executionReference()).isEqualTo("async-job:41"));
    }
    @Test void standardSignersUseTheFinalMessageAndTypedSelectedMaterial() {
        material(CredentialAuthenticationScheme.HTTP_MESSAGE_SIGNATURE,new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,Base64.getEncoder().encodeToString(new byte[32])));
        var hmac=profile(HttpAuthType.HTTP_MESSAGE_SIGNATURE,new HttpAuthOptions(null,"partner-key",List.of("@method","@target-uri","content-digest"),null,null));
        try(var prepared=authentication.prepare(context,hmac,unsigned(hmac),deadline)) {
            assertThat(prepared.headers()).containsKeys("Signature","Signature-Input","Content-Digest");
            assertThat(prepared.headers().get("Signature-Input")).contains("nonce=","expires=");prepared.admitDispatch();
        }
        material(CredentialAuthenticationScheme.AWS_SIGV4,new CredentialMaterial.AwsAccessKey("AKIDEXAMPLE","synthetic-secret","synthetic-session-token",null));
        var aws=profile(HttpAuthType.AWS_SIGV4,new HttpAuthOptions(null,null,List.of(),"us-east-1","execute-api"));
        try(var prepared=authentication.prepare(context,aws,unsigned(aws),deadline)) {
            assertThat(prepared.headers().get("Authorization")).contains("AWS4-HMAC-SHA256","us-east-1/execute-api");
            assertThat(prepared.headers()).containsEntry("X-Amz-Security-Token","synthetic-session-token");
        }
    }
    @Test void networkAuthenticationCannotJoinAnAmbientBusinessTransaction() {
        doThrow(new IllegalStateException("CREDENTIAL_NETWORK_TRANSACTION_ACTIVE")).when(transactions).requireNoTransaction();
        var profile=profile(HttpAuthType.BASIC,HttpAuthOptions.empty());
        assertThatThrownBy(()->authentication.prepare(context,profile,unsigned(profile),deadline)).hasMessage("HTTP_CREDENTIAL_UNAVAILABLE");
        verifyNoInteractions(access,tokens,tls);
    }

    @Test void oauthAndTlsUseTheSameCompositeDispatchGuardAndCertificateBoundTokensRequireTheirExactIdentity() throws Exception {
        var bundle=composite(CredentialAuthenticationScheme.OAUTH2_CLIENT_CREDENTIALS,new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"client-secret",null));
        var token=mock(io.saasforge.credential.core.service.OAuthTokenLease.class);
        var guard=mock(io.saasforge.credential.port.CredentialUseConstraint.class);
        when(token.token()).thenReturn("managed-access");when(token.useConstraint()).thenReturn(guard);when(tokens.acquire(any(),eq(7L))).thenReturn(token);
        String identity=new io.saasforge.credential.core.model.CredentialTlsIdentityReference(new io.saasforge.credential.core.model.CredentialScope(10L,20L),31L,1,"f".repeat(64)).value();
        when(token.requiredTlsIdentity()).thenReturn(identity);
        var profile=HttpEndpointProfile.create(3L,10L,20L,"partner","Partner",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.OAUTH2_CLIENT_CREDENTIALS,
                new HttpAuthenticationBinding(7L,9L,HttpAuthOptions.empty()),Duration.ofSeconds(30),Instant.EPOCH,8L);
        try(var prepared=authentication.prepare(context,profile,unsigned(profile),deadline)) {
            assertThat(prepared.headers()).containsEntry("Authorization","Bearer managed-access");prepared.admitDispatch();prepared.responseReceived(401);
        }
        verify(permit).consume();verify(token).invalidate();verify(token).close();verify(bundle).close();
        @SuppressWarnings("unchecked") var captured=ArgumentCaptor.forClass((Class<List<CredentialAccessService.MaterialRequest>>)(Class<?>)List.class);
        verify(access).openMaterials(captured.capture());assertThat(captured.getValue().getFirst().constraint()).isSameAs(guard);
        when(token.requiredTlsIdentity()).thenReturn("different-certificate");
        assertThatThrownBy(()->authentication.prepare(context,profile,unsigned(profile),deadline)).hasMessage("HTTP_CREDENTIAL_UNAVAILABLE");
    }
    private io.saasforge.credential.core.service.CredentialMaterialBundle composite(CredentialAuthenticationScheme scheme,CredentialMaterial material) throws Exception {
        var bundle=mock(io.saasforge.credential.core.service.CredentialMaterialBundle.class);when(bundle.permit()).thenReturn(permit);
        var primary=mock(CredentialBinding.class);when(primary.scheme()).thenReturn(scheme);
        var certificateBinding=mock(CredentialBinding.class);when(certificateBinding.scheme()).thenReturn(CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE);
        var root=mock(io.saasforge.credential.core.model.CredentialRecord.class);
        when(root.scope()).thenReturn(new io.saasforge.credential.core.model.CredentialScope(10L,20L));when(root.id()).thenReturn(31L);when(root.currentVersion()).thenReturn(1L);
        when(root.kind()).thenReturn(io.saasforge.credential.core.model.CredentialKind.CLIENT_CERTIFICATE);
        var certificate=new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,"synthetic-container",null,"synthetic-password");
        when(bundle.entry(7L)).thenReturn(new io.saasforge.credential.core.service.CredentialMaterialBundle.Entry(mock(io.saasforge.credential.core.model.CredentialRecord.class),primary,material));
        when(bundle.entry(9L)).thenReturn(new io.saasforge.credential.core.service.CredentialMaterialBundle.Entry(root,certificateBinding,certificate));
        when(access.openMaterials(any())).thenReturn(bundle);
        when(tls.create(certificate)).thenReturn(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory.Identity(javax.net.ssl.SSLContext.getDefault(),"f".repeat(64),deadline));
        return bundle;
    }

    private void material(CredentialAuthenticationScheme scheme, CredentialMaterial material) {
        when(access.openMaterial(any(), eq(7L))).thenReturn(lease);
        when(lease.material()).thenReturn(material);
        when(lease.permit()).thenReturn(permit);
        var binding = mock(CredentialBinding.class);
        when(binding.scheme()).thenReturn(scheme);
        when(lease.binding()).thenReturn(binding);
    }

    private HttpEndpointProfile profile(HttpAuthType type, HttpAuthOptions options) {
        return HttpEndpointProfile.create(3L, 10L, 20L, "partner", "Partner", URI.create("https://example.com"),
                List.of("/*"), Set.of("POST"), Set.of(), false, type, new HttpAuthenticationBinding(7L, null, options),
                Duration.ofSeconds(30), Instant.EPOCH, 8L);
    }
    private UnsignedHttpRequest unsigned(HttpEndpointProfile profile) {
        return new UnsignedHttpRequest(profile.resolveTargetUri("/run"), "POST", Map.of(), new byte[0]);
    }
}
