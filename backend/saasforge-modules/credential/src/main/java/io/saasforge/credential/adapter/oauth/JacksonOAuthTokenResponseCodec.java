package io.saasforge.credential.adapter.oauth;

import io.saasforge.credential.core.oauth.model.OAuthScopes;
import io.saasforge.credential.core.oauth.model.OAuthTokenResponse;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.oauth.OAuthTokenResponseCodec;
import io.saasforge.error.ErrorType;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.util.Objects;

/** Parse an untrusted bounded protocol response; no parser/provider text survives the error boundary. */
public final class JacksonOAuthTokenResponseCodec implements OAuthTokenResponseCodec {
    private final ObjectReader reader;
    public JacksonOAuthTokenResponseCodec(ObjectMapper mapper) {
        reader = Objects.requireNonNull(mapper).readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    @Override public OAuthTokenResponse decode(int statusCode, byte[] body) {
        try {
            if (body == null || body.length == 0 || body.length > 256 * 1024 || statusCode < 100 || statusCode > 599) throw invalid();
            JsonNode tree = reader.readValue(body);
            if (!tree.isObject()) throw invalid();
            if (statusCode >= 200 && statusCode < 300) {
                if (tree.has("error") || !"Bearer".equalsIgnoreCase(requiredText(tree,"token_type"))) throw invalid();
                String scope = optionalText(tree,"scope");
                Long refreshExpiry = seconds(tree,"refresh_token_expires_in");
                Long alternateRefreshExpiry = seconds(tree,"refresh_expires_in");
                if (refreshExpiry != null && alternateRefreshExpiry != null && !refreshExpiry.equals(alternateRefreshExpiry)) throw invalid();
                return new OAuthTokenResponse.Success(requiredText(tree,"access_token"),optionalText(tree,"refresh_token"),
                        seconds(tree,"expires_in"),scope == null ? null : OAuthScopes.parse(scope),
                        refreshExpiry == null ? alternateRefreshExpiry : refreshExpiry);
            }
            if (tree.has("access_token") || tree.has("refresh_token")) throw invalid();
            return new OAuthTokenResponse.Failure(OAuthTokenResponse.Error.fromWire(requiredText(tree,"error")));
        } catch (RuntimeException invalidResponse) {
            throw invalid();
        }
    }

    private static String requiredText(JsonNode tree,String field) {
        String value = optionalText(tree,field);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }
    private static String optionalText(JsonNode tree,String field) {
        JsonNode value = tree.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isString()) throw invalid();
        return value.asText();
    }
    private static Long seconds(JsonNode tree,String field) {
        JsonNode value = tree.get(field);
        if (value == null || value.isNull()) return null;
        long seconds;
        if (value.isIntegralNumber() && value.canConvertToLong()) seconds = value.asLong();
        else if (value.isString() && value.asText().matches("[1-9][0-9]{0,8}")) seconds = Long.parseLong(value.asText());
        else throw invalid();
        if (seconds <= 0 || seconds > OAuthTokenResponse.MAX_EXPIRY_SECONDS) throw invalid();
        return seconds;
    }
    private static CredentialException invalid() { return new CredentialException(ErrorType.INTERNAL,"OAUTH_TOKEN_RESPONSE_INVALID"); }
}
