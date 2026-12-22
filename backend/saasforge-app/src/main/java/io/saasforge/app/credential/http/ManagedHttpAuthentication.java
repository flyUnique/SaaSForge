package io.saasforge.app.credential.http;

import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.signing.AwsSigV4;
import io.saasforge.credential.adapter.signing.HttpMessageSignature;
import io.saasforge.credential.adapter.signing.SigningHttpMessage;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.core.service.CredentialMaterialBundle;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpAuthenticationPort;
import io.saasforge.httpclient.port.PreparedHttpAuthentication;
import io.saasforge.httpclient.port.UnsignedHttpRequest;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/** Application bridge: neither reusable module depends on the other. */
public final class ManagedHttpAuthentication implements HttpAuthenticationPort {
    private final CredentialAccessService access;
    private final OAuthTokenService tokens;
    private final CredentialTlsIdentityFactory certificates;
    private final HttpMessageSignature hmac;
    private final AwsSigV4 aws;
    private final CredentialUnitOfWork transactions;
    public ManagedHttpAuthentication(CredentialAccessService access, OAuthTokenService tokens, CredentialTlsIdentityFactory certificates,
            HttpMessageSignature hmac, AwsSigV4 aws, CredentialUnitOfWork transactions) {
        this.access = Objects.requireNonNull(access); this.tokens = Objects.requireNonNull(tokens);
        this.certificates = Objects.requireNonNull(certificates); this.hmac = Objects.requireNonNull(hmac);
        this.aws = Objects.requireNonNull(aws); this.transactions = Objects.requireNonNull(transactions);
    }

    @Override public PreparedHttpAuthentication prepare(HttpCallContext context, HttpEndpointProfile profile,
            UnsignedHttpRequest request, Instant deadline) {
        CredentialMaterialLease lease = null;
        CredentialMaterialBundle bundle = null;
        try {
            transactions.requireNoTransaction();
            if (!context.appId().equals(profile.appId()) || !context.tenantId().equals(profile.tenantId())) throw unavailable();
            boolean tls = profile.authentication().tlsBindingId() != null;
            if (profile.authType() == HttpAuthType.NONE && !tls) return PreparedHttpAuthentication.empty();
            var use = new CredentialUseContext(context.securityContext(),
                    new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE, profile.id()),
                    HttpProfileCredentialService.AUTH_PURPOSE, request.uri(), deadline, context.executionReference(), profile.versionNo());
            if (profile.authType() == HttpAuthType.OAUTH2_CLIENT_CREDENTIALS || profile.authType() == HttpAuthType.OAUTH2_AUTHORIZATION_CODE) {
                var token = tokens.acquire(use, profile.authentication().credentialBindingId());
                try {
                    var headers = Map.of("Authorization", "Bearer " + token.token());
                    requireHeaderBounds(headers);
                    if (!tls) {
                        if (token.requiredTlsIdentity() != null) throw unavailable();
                        return new PreparedHttpAuthentication(headers, null, token.permit()::consume,
                                status -> { if (status == 401) token.invalidate(); }, token::close);
                    }
                    var tlsUse = new CredentialUseContext(context.securityContext(), use.consumer(), HttpProfileCredentialService.TLS_PURPOSE,
                            request.uri(), deadline, context.executionReference(), profile.versionNo());
                    bundle = access.openMaterials(java.util.List.of(new CredentialAccessService.MaterialRequest(use,
                            profile.authentication().credentialBindingId(), token.useConstraint()),
                            new CredentialAccessService.MaterialRequest(tlsUse, profile.authentication().tlsBindingId())));
                    var certificate = bundle.entry(profile.authentication().tlsBindingId());
                    if (certificate.binding().scheme() != CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE
                            || !(certificate.material() instanceof CredentialMaterial.ClientCertificate material)) throw unavailable();
                    var identity = certificates.create(material);
                    String actual = io.saasforge.credential.core.model.CredentialTlsIdentityReference.from(certificate.credential(), identity.fingerprint()).value();
                    if (token.requiredTlsIdentity() != null && !token.requiredTlsIdentity().equals(actual)) throw unavailable();
                    var owned = bundle;
                    return new PreparedHttpAuthentication(headers, identity.sslContext(), owned.permit()::consume,
                            status -> { if (status == 401) token.invalidate(); }, () -> { try { token.close(); } finally { owned.close(); } });
                } catch (RuntimeException failure) { token.close(); throw failure; }
            }
            if (tls) {
                var requests = new ArrayList<CredentialAccessService.MaterialRequest>();
                if (profile.authType() != HttpAuthType.NONE) requests.add(new CredentialAccessService.MaterialRequest(use, profile.authentication().credentialBindingId()));
                var tlsUse = new CredentialUseContext(context.securityContext(), use.consumer(), HttpProfileCredentialService.TLS_PURPOSE,
                        request.uri(), deadline, context.executionReference(), profile.versionNo());
                requests.add(new CredentialAccessService.MaterialRequest(tlsUse, profile.authentication().tlsBindingId()));
                bundle = access.openMaterials(requests);
                var certificate = bundle.entry(profile.authentication().tlsBindingId());
                if (certificate.binding().scheme() != CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE
                        || !(certificate.material() instanceof CredentialMaterial.ClientCertificate material)) throw unavailable();
                var identity = certificates.create(material);
                Map<String,String> headers = Map.of();
                if (profile.authType() != HttpAuthType.NONE) {
                    var primary = bundle.entry(profile.authentication().credentialBindingId());
                    if (primary.binding().scheme() != CredentialAuthenticationScheme.valueOf(profile.authType().name())) throw unavailable();
                    headers = headers(profile, request, primary.material(), deadline);
                }
                requireHeaderBounds(headers);
                var owned = bundle;
                return new PreparedHttpAuthentication(headers, identity.sslContext(), owned.permit()::consume, status -> { }, owned::close);
            }
            lease = access.openMaterial(use, profile.authentication().credentialBindingId());
            if (lease.binding().scheme() != CredentialAuthenticationScheme.valueOf(profile.authType().name())) throw unavailable();
            var headers = headers(profile, request, lease.material(), deadline);
            requireHeaderBounds(headers);
            var owned = lease;
            return new PreparedHttpAuthentication(headers, null, owned.permit()::consume, s -> { }, owned::close);
        } catch (RuntimeException failure) {
            if (lease != null) lease.close();
            if (bundle != null) bundle.close();
            throw unavailable();
        }
    }

    private Map<String,String> headers(HttpEndpointProfile profile, UnsignedHttpRequest request, CredentialMaterial material, Instant deadline) {
        return switch (profile.authType()) {
            case BASIC -> basic(material);
            case BEARER -> bearer(material);
            case API_KEY -> apiKey(profile, material);
            case HTTP_MESSAGE_SIGNATURE -> {
                if (!(material instanceof CredentialMaterial.SigningKey key)) throw unavailable();
                yield hmac.sign(message(request), key, profile.authentication().options().signingKeyId(),
                        profile.authentication().options().signedComponents(), deadline).headers();
            }
            case AWS_SIGV4 -> {
                if (!(material instanceof CredentialMaterial.AwsAccessKey key)) throw unavailable();
                yield aws.sign(message(request), key, profile.authentication().options().awsRegion(), profile.authentication().options().awsService(), deadline).headers();
            }
            default -> throw unavailable();
        };
    }
    private static SigningHttpMessage message(UnsignedHttpRequest request) { return new SigningHttpMessage(request.uri(), request.method(), request.headers(), request.body()); }
    private static void requireHeaderBounds(Map<String,String> headers) {
        if (headers.values().stream().anyMatch(value -> value.getBytes(StandardCharsets.UTF_8).length > 64 * 1024)) throw unavailable();
    }

    private static Map<String, String> basic(CredentialMaterial material) {
        if (!(material instanceof CredentialMaterial.UsernamePassword basic) || basic.username().contains(":")
                || basic.username().chars().anyMatch(Character::isISOControl)
                || basic.password().chars().anyMatch(Character::isISOControl)) throw unavailable();
        byte[] value = (basic.username() + ":" + basic.password()).getBytes(StandardCharsets.UTF_8);
        try { return Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString(value)); }
        finally { Arrays.fill(value, (byte) 0); }
    }

    private static Map<String, String> bearer(CredentialMaterial material) {
        if (!(material instanceof CredentialMaterial.BearerToken bearer) || !bearer.token().matches("[A-Za-z0-9._~+/-]+=*")) throw unavailable();
        return Map.of("Authorization", "Bearer " + bearer.token());
    }

    private static Map<String, String> apiKey(HttpEndpointProfile profile, CredentialMaterial material) {
        if (!(material instanceof CredentialMaterial.ApiKey apiKey)) throw unavailable();
        return Map.of(profile.authentication().options().effectiveApiKeyHeader(), apiKey.key());
    }

    private static HttpCallException unavailable() {
        return new HttpCallException("HTTP_CREDENTIAL_UNAVAILABLE", HttpCallException.Outcome.NOT_SENT, null);
    }
}
