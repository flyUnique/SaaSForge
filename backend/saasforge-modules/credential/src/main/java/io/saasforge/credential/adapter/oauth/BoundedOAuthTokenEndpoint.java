package io.saasforge.credential.adapter.oauth;

import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.credential.adapter.crypto.CredentialPrivateKeys;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthScopes;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Registered endpoint only; preparation cannot send, and a prepared native request can send once. */
public final class BoundedOAuthTokenEndpoint implements OAuthTokenEndpointPort {
    @FunctionalInterface public interface Resolver { List<InetAddress> resolve(String host, Duration budget) throws Exception; }
    private static final SecureRandom RANDOM = new SecureRandom();
    private final BoundedPinnedHttpTransport transport;
    private final Resolver resolver;
    private final Clock clock;
    public BoundedOAuthTokenEndpoint(Clock clock) { this(new BoundedPinnedHttpTransport(), BoundedDnsLookup::resolve, clock); }
    public BoundedOAuthTokenEndpoint(BoundedPinnedHttpTransport transport, Resolver resolver, Clock clock) {
        this.transport = java.util.Objects.requireNonNull(transport);
        this.resolver = java.util.Objects.requireNonNull(resolver);
        this.clock = java.util.Objects.requireNonNull(clock);
    }
    @Override public Prepared prepare(Request request) {
        try {
            var config = request.configuration();
            if (request.client().authentication() != config.clientAuthentication() || (config.tokenPolicy().tlsBindingId() != null) != (request.tlsContext() != null)) throw new Failure(true);
            Instant deadline = request.operation().requestDeadline().isBefore(clock.instant().plusSeconds(config.tokenPolicy().timeoutSeconds()))
                    ? request.operation().requestDeadline() : clock.instant().plusSeconds(config.tokenPolicy().timeoutSeconds());
            boolean revocation = request.operation().kind() == io.saasforge.credential.core.oauth.model.OAuthTokenOperation.Kind.REVOKE;
            URI uri = revocation ? java.util.Objects.requireNonNull(config.endpoints().revocation()) : config.endpoints().token();
            List<InetAddress> addresses = List.copyOf(resolver.resolve(uri.getHost(), remaining(deadline)));
            if (addresses.isEmpty() || !config.tokenPolicy().allowPrivateNetwork() && addresses.stream().anyMatch(a -> !PublicNetworkAddress.isPublicAddress(a))) throw new Failure(true);
            var form = new LinkedHashMap<String,String>();
            switch (request.operation().kind()) {
                case CLIENT_CREDENTIALS -> form.put("grant_type", "client_credentials");
                case REFRESH -> { form.put("grant_type", "refresh_token"); form.put("refresh_token", required(request.refreshToken())); }
                case CODE_EXCHANGE -> {
                    form.put("grant_type", "authorization_code"); form.put("code", required(request.authorizationCode()));
                    form.put("redirect_uri", config.endpoints().redirect().toString()); form.put("code_verifier", required(request.verifier()));
                }
                case REVOKE -> { form.put("token", required(request.revocationToken())); form.put("token_type_hint", "refresh_token"); }
            }
            if (!revocation && request.operation().kind() != io.saasforge.credential.core.oauth.model.OAuthTokenOperation.Kind.CODE_EXCHANGE
                    && !request.operation().key().scopes().isEmpty()) form.put("scope", OAuthScopes.format(request.operation().key().scopes()));
            if (!revocation && request.operation().key().audience() != null && config.authorizationPolicy().audienceParameter() != OAuthClientConfiguration.AudienceParameter.NONE) {
                form.put(config.authorizationPolicy().audienceParameter() == OAuthClientConfiguration.AudienceParameter.RESOURCE ? "resource" : "audience", request.operation().key().audience());
            }
            var headers = new LinkedHashMap<String,String>();
            headers.put("Content-Type", "application/x-www-form-urlencoded"); headers.put("Accept", "application/json");
            switch (config.clientAuthentication()) {
                case CLIENT_SECRET_BASIC -> {
                    byte[] credentials = (encode(config.clientId()) + ":" + encode(request.client().clientSecret())).getBytes(StandardCharsets.UTF_8);
                    try { headers.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials)); }
                    finally { Arrays.fill(credentials, (byte) 0); }
                }
                case CLIENT_SECRET_POST -> { form.put("client_id", config.clientId()); form.put("client_secret", request.client().clientSecret()); }
                case NONE -> form.put("client_id", config.clientId());
                case PRIVATE_KEY_JWT -> {
                    form.put("client_id", config.clientId());
                    form.put("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
                    form.put("client_assertion", assertion(request, deadline, uri));
                }
            }
            byte[] body = form.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                    .collect(java.util.stream.Collectors.joining("&")).getBytes(StandardCharsets.UTF_8);
            form.clear();
            remaining(deadline);
            return new NativeRequest(uri, addresses, headers, body, deadline, config.tokenPolicy().maximumResponseBytes(), request.tlsContext() == null ? transport : new BoundedPinnedHttpTransport(request.tlsContext()));
        } catch (Exception invalid) { throw new Failure(true); }
    }
    private final class NativeRequest implements Prepared {
        private final URI uri;
        private final List<InetAddress> addresses;
        private final Map<String,String> headers;
        private byte[] body;
        private final Instant deadline;
        private final int maximum;
        private boolean sent;
        private final BoundedPinnedHttpTransport selectedTransport;
        NativeRequest(URI uri, List<InetAddress> addresses, Map<String,String> headers, byte[] body, Instant deadline, int maximum, BoundedPinnedHttpTransport selectedTransport) {
            this.selectedTransport=selectedTransport; this.uri = uri; this.addresses = addresses; this.headers = headers; this.body = body; this.deadline = deadline; this.maximum = maximum;
        }
        @Override public synchronized Response send() {
            if (sent || body == null) throw new Failure(true);
            Duration budget = remaining(deadline);
            sent = true;
            try {
                var response = selectedTransport.post(new BoundedPinnedHttpTransport.Request(uri, addresses, headers, body, budget, maximum));
                return new Response(response.status(), response.body());
            } catch (RuntimeException unavailable) { throw new Failure(false); }
        }
        @Override public synchronized void close() {
            if (body != null) Arrays.fill(body, (byte) 0);
            body = null; headers.clear();
        }
        @Override public String toString() { return "OAuthNativePrepared[REDACTED]"; }
    }
    private String assertion(Request request, Instant deadline, URI endpoint) throws Exception {
        var material = request.client().privateKey();
        String algorithm = material.algorithm() == CredentialMaterial.SigningAlgorithm.RSA_PKCS8 ? "RS256" : "ES256";
        var json = new JsonMapper(); // JWT NumericDate is numeric; business ID serialization does not apply.
        var header = json.createObjectNode().put("typ", "JWT").put("alg", algorithm);
        if (request.configuration().authorizationPolicy().assertionKeyId() != null) header.put("kid", request.configuration().authorizationPolicy().assertionKeyId());
        byte[] nonce = new byte[32]; RANDOM.nextBytes(nonce);
        long issued = clock.instant().getEpochSecond();
        long expiry = Math.min(issued + 60, deadline.getEpochSecond());
        if (expiry <= issued) throw new Failure(true);
        var claims = json.createObjectNode().put("iss", request.configuration().clientId()).put("sub", request.configuration().clientId())
                .put("aud", endpoint.toString()).put("iat", issued).put("exp", expiry)
                .put("jti", Base64.getUrlEncoder().withoutPadding().encodeToString(nonce));
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String input = encoder.encodeToString(json.writeValueAsBytes(header)) + "." + encoder.encodeToString(json.writeValueAsBytes(claims));
        var signature = Signature.getInstance(algorithm.equals("RS256") ? "SHA256withRSA" : "SHA256withECDSAinP1363Format");
        signature.initSign(CredentialPrivateKeys.parse(material)); signature.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + encoder.encodeToString(signature.sign());
    }
    private Duration remaining(Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isNegative() || remaining.isZero()) throw new Failure(true);
        return remaining;
    }
    private static String required(String value) { if (value == null || value.isBlank()) throw new Failure(true); return value; }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
