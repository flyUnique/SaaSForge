package io.saasforge.app.credential.oauth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterial.ClientAuthentication;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

final class OAuthLifecycleFixtureIssuer {
    static final String AUTHORIZE = "/lifecycle/authorize";
    static final String TOKEN = "/lifecycle/token";
    static final String REVOKE = "/lifecycle/revoke";
    static final String RESOURCE = "/lifecycle/resource";
    static final String AUTHORIZATION_CLIENT = "browser-authorization";
    static final String BASIC_CLIENT = "browser-basic";
    static final String POST_CLIENT = "browser-post";
    static final String JWT_CLIENT = "browser-jwt";
    static final int TOKEN_TTL_SECONDS = 5;
    private static final String CLIENT_SECRET = "fixture-browser-secret";

    private final JsonMapper json = new JsonMapper();
    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private final Map<String, String> refreshTokens = new ConcurrentHashMap<>();
    private final Map<String, Instant> accessTokens = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> clientCredentials = new ConcurrentHashMap<>();
    private final AtomicInteger exchanges = new AtomicInteger();
    private final AtomicInteger refreshes = new AtomicInteger();
    private final AtomicInteger revocations = new AtomicInteger();
    private final AtomicInteger resources = new AtomicInteger();
    private final KeyPair signingKey = generateKey();

    CredentialMaterial.OAuth2Client credential(String client) {
        return switch (client) {
            case AUTHORIZATION_CLIENT, BASIC_CLIENT ->
                    new CredentialMaterial.OAuth2Client(ClientAuthentication.CLIENT_SECRET_BASIC, CLIENT_SECRET, null);
            case POST_CLIENT ->
                    new CredentialMaterial.OAuth2Client(ClientAuthentication.CLIENT_SECRET_POST, CLIENT_SECRET, null);
            case JWT_CLIENT -> new CredentialMaterial.OAuth2Client(ClientAuthentication.PRIVATE_KEY_JWT, null,
                    new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.RSA_PKCS8,
                            Base64.getEncoder().encodeToString(signingKey.getPrivate().getEncoded())));
            default -> throw new IllegalArgumentException("Unknown controlled OAuth client");
        };
    }

    void register(HttpsServer server) {
        String issuer = "https://as.oauth.test:" + server.getAddress().getPort();
        server.createContext(AUTHORIZE, exchange -> authorize(exchange, issuer));
        server.createContext(TOKEN, exchange -> token(exchange, issuer + TOKEN));
        server.createContext(REVOKE, exchange -> revoke(exchange, issuer + REVOKE));
        server.createContext(RESOURCE, this::resource);
    }

    int clientCredentialCalls(String client) {
        return clientCredentials.getOrDefault(client, new AtomicInteger()).get();
    }

    int exchanges() { return exchanges.get(); }
    int refreshes() { return refreshes.get(); }
    int revocations() { return revocations.get(); }
    int resources() { return resources.get(); }

    private void authorize(HttpExchange exchange, String issuer) throws IOException {
        try (exchange) {
            var query = UriQueryParameters.singleValues(exchange.getRequestURI());
            if (!"GET".equals(exchange.getRequestMethod()) || !AUTHORIZATION_CLIENT.equals(query.get("client_id"))
                    || !"S256".equals(query.get("code_challenge_method"))) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            String code = OAuthProofs.random();
            codes.put(code, query.get("code_challenge"));
            String fields = "code=" + code + "&state=" + query.get("state") + "&iss="
                    + java.net.URLEncoder.encode(issuer, StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Location", query.get("redirect_uri") + "?" + fields);
            exchange.sendResponseHeaders(303, -1);
        }
    }

    private void token(HttpExchange exchange, String audience) throws IOException {
        try (exchange) {
            var form = form(exchange);
            String client = authenticatedClient(exchange, form, audience);
            if (!"POST".equals(exchange.getRequestMethod()) || client == null) {
                sendJson(exchange, 400, Map.of("error", "invalid_client"));
                return;
            }
            switch (form.getOrDefault("grant_type", "")) {
                case "client_credentials" -> {
                    if (AUTHORIZATION_CLIENT.equals(client)) {
                        sendJson(exchange, 400, Map.of("error", "unauthorized_client"));
                        return;
                    }
                    clientCredentials.computeIfAbsent(client, key -> new AtomicInteger()).incrementAndGet();
                    issue(exchange, client, false);
                }
                case "authorization_code" -> {
                    String code = form.get("code");
                    String verifier = form.get("code_verifier");
                    String challenge = code == null ? null : codes.remove(code);
                    if (!AUTHORIZATION_CLIENT.equals(client) || verifier == null || challenge == null
                            || !challenge.equals(OAuthProofs.challenge(verifier))) {
                        sendJson(exchange, 400, Map.of("error", "invalid_grant"));
                        return;
                    }
                    exchanges.incrementAndGet();
                    issue(exchange, client, true);
                }
                case "refresh_token" -> {
                    int attempt = refreshes.incrementAndGet();
                    String refresh = form.get("refresh_token");
                    if (refresh == null || !client.equals(refreshTokens.remove(refresh))) {
                        sendJson(exchange, 400, Map.of("error", "invalid_grant"));
                        return;
                    }
                    if (attempt == 2) return;
                    issue(exchange, client, true);
                }
                default -> sendJson(exchange, 400, Map.of("error", "unsupported_grant_type"));
            }
        }
    }

    private void revoke(HttpExchange exchange, String audience) throws IOException {
        try (exchange) {
            var form = form(exchange);
            String client = authenticatedClient(exchange, form, audience);
            String refresh = form.get("token");
            if (!"POST".equals(exchange.getRequestMethod()) || client == null || refresh == null
                    || !refreshTokens.remove(refresh, client)) {
                sendJson(exchange, 400, Map.of("error", "invalid_grant"));
                return;
            }
            revocations.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
        }
    }

    private void resource(HttpExchange exchange) throws IOException {
        try (exchange) {
            resources.incrementAndGet();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            Instant expiry = authorization != null && authorization.startsWith("Bearer ")
                    ? accessTokens.get(authorization.substring(7)) : null;
            boolean allowed = "GET".equals(exchange.getRequestMethod()) && expiry != null && Instant.now().isBefore(expiry);
            exchange.sendResponseHeaders(allowed ? 204 : 401, -1);
        }
    }

    private String authenticatedClient(HttpExchange exchange, Map<String, String> form, String audience) {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        if (authorization != null) {
            for (String client : new String[]{AUTHORIZATION_CLIENT, BASIC_CLIENT}) {
                String expected = Base64.getEncoder().encodeToString((client + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
                if (authorization.equals("Basic " + expected) && !form.containsKey("client_secret")) return client;
            }
            return null;
        }
        String client = form.get("client_id");
        if (POST_CLIENT.equals(client) && CLIENT_SECRET.equals(form.get("client_secret"))) return client;
        if (JWT_CLIENT.equals(client) && validAssertion(form, audience)) return client;
        return null;
    }

    private boolean validAssertion(Map<String, String> form, String audience) {
        if (!"urn:ietf:params:oauth:client-assertion-type:jwt-bearer".equals(form.get("client_assertion_type"))) return false;
        String assertion = form.get("client_assertion");
        if (assertion == null) return false;
        String[] parts = assertion.split("\\.");
        if (parts.length != 3) return false;
        try {
            var decoder = Base64.getUrlDecoder();
            var header = json.readTree(decoder.decode(parts[0]));
            var claims = json.readTree(decoder.decode(parts[1]));
            long now = Instant.now().getEpochSecond();
            long issued = claims.path("iat").asLong();
            long expires = claims.path("exp").asLong();
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(signingKey.getPublic());
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            return "RS256".equals(header.path("alg").asText())
                    && JWT_CLIENT.equals(claims.path("iss").asText()) && JWT_CLIENT.equals(claims.path("sub").asText())
                    && audience.equals(claims.path("aud").asText())
                    && issued >= now - 10 && issued <= now && expires > now && expires - issued <= 10
                    && signature.verify(decoder.decode(parts[2]));
        } catch (GeneralSecurityException | RuntimeException invalid) {
            return false;
        }
    }

    private void issue(HttpExchange exchange, String client, boolean includeRefresh) throws IOException {
        String access = OAuthProofs.random();
        accessTokens.put(access, Instant.now().plusSeconds(TOKEN_TTL_SECONDS));
        var result = json.createObjectNode();
        result.put("access_token", access);
        result.put("expires_in", TOKEN_TTL_SECONDS);
        result.put("token_type", "Bearer");
        if (includeRefresh) {
            String refresh = OAuthProofs.random();
            refreshTokens.put(refresh, client);
            result.put("refresh_token", refresh);
        }
        sendJson(exchange, 200, result);
    }

    private Map<String, String> form(HttpExchange exchange) throws IOException {
        return UriQueryParameters.singleEncodedValues(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private void sendJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] body = json.writeValueAsBytes(payload);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    private static KeyPair generateKey() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Controlled OAuth signing key unavailable", unavailable);
        }
    }
}
