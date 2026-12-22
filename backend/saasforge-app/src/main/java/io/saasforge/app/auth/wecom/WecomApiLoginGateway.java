package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.external.ExternalLoginVerifiedIdentity;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Exchanges an Enterprise WeChat OAuth code for a verified internal user identity. */
public final class WecomApiLoginGateway implements WecomLoginGateway {
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private final HttpClient client;
    private final Clock clock;
    private final JsonMapper json = JsonContractSupport.strictMapper();

    public WecomApiLoginGateway(HttpClient client, Clock clock) {
        this.client = Objects.requireNonNull(client);
        this.clock = Objects.requireNonNull(clock);
        if (client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("Enterprise WeChat requests must not follow redirects");
        }
    }

    @Override
    public ExternalLoginVerifiedIdentity resolve(WecomSsoPolicy policy, String code) {
        if (code == null || code.isBlank() || code.length() > 512
                || code.chars().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        JsonNode token = get(URI.create(policy.apiEndpoint().toASCIIString() + "/gettoken?corpid="
                + encoded(policy.corpId()) + "&corpsecret=" + encoded(policy.clientSecret())));
        String accessToken = text(token, "access_token", 4096);
        long expiresIn = positive(token, "expires_in", 1, 7200);
        JsonNode user = get(URI.create(policy.apiEndpoint().toASCIIString() + "/user/getuserinfo?access_token="
                + encoded(accessToken) + "&code=" + encoded(code)));
        String userId = textOrNull(user, "UserId");
        if (userId == null) {
            userId = textOrNull(user, "userid");
        }
        if (userId == null) {
            throw invalid();
        }
        Instant expiresAt = clock.instant().plusSeconds(Math.min(expiresIn, 600));
        return new ExternalLoginVerifiedIdentity(policy.sourceKey(), userId, expiresAt);
    }

    private JsonNode get(URI uri) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT)
                    .header("Accept", "application/json")
                    .GET().build();
            HttpResponse<byte[]> response = client.send(request, BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
            if (response.statusCode() != 200) {
                throw invalid();
            }
            JsonNode body = json.readTree(response.body());
            if (body == null || !body.isObject() || number(body, "errcode") != 0) {
                throw invalid();
            }
            return body;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw invalid();
        } catch (AuthTokenException rejected) {
            throw rejected;
        } catch (Exception rejected) {
            throw invalid();
        }
    }

    private static String text(JsonNode object, String field, int max) {
        String value = textOrNull(object, field);
        if (value == null || value.length() > max) {
            throw invalid();
        }
        return value;
    }

    private static String textOrNull(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || value.isNull() || !value.isTextual() || value.textValue().isBlank()
                || value.textValue().chars().anyMatch(Character::isISOControl)) {
            return null;
        }
        return value.textValue();
    }

    private static long positive(JsonNode object, String field, long min, long max) {
        long value = number(object, field);
        if (value < min || value > max) {
            throw invalid();
        }
        return value;
    }

    private static long number(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalid();
        }
        return value.longValue();
    }

    private static String encoded(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private static AuthTokenException invalid() {
        return new AuthTokenException("Enterprise WeChat authorization was rejected");
    }
}
