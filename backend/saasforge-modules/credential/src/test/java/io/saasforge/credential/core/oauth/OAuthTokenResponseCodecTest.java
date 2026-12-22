package io.saasforge.credential.core.oauth;

import io.saasforge.credential.adapter.oauth.JacksonOAuthTokenResponseCodec;
import io.saasforge.credential.core.oauth.model.OAuthTokenResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthTokenResponseCodecTest {
    private final JacksonOAuthTokenResponseCodec codec=new JacksonOAuthTokenResponseCodec(new JsonMapper());

    @Test
    void acceptsOnlyBearerAndPositiveBoundedExpiryWithoutRetainingProviderExtensions() {
        var response=(OAuthTokenResponse.Success)codec.decode(200,bytes("""
                {"access_token":"sentinel-access","token_type":"bearer","expires_in":"3600",
                 "refresh_token":"sentinel-refresh","scope":"read write","refresh_expires_in":7200,"id_token":"sentinel-id"}
                """));
        assertThat(response.accessToken()).isEqualTo("sentinel-access");
        assertThat(response.expiresIn()).isEqualTo(3600L);
        assertThat(response.refreshExpiresIn()).isEqualTo(7200L);
        assertThat(response.scopes()).containsExactlyInAnyOrder("read","write");
        assertThat(response.toString()).doesNotContain("sentinel");
        var noExpiry=(OAuthTokenResponse.Success)codec.decode(200,bytes("{\"access_token\":\"token\",\"token_type\":\"Bearer\"}"));
        assertThat(noExpiry.expiresIn()).isNull();
        assertThat(noExpiry.scopes()).isNull();
    }

    @Test
    void invalidOrAmbiguousResponsesNeverLeakSubmittedSecretsThroughErrors() {
        for(String json:new String[]{
                "{\"access_token\":\"sentinel-one\",\"access_token\":\"sentinel-two\",\"token_type\":\"Bearer\"}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"DPoP\"}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"expires_in\":0}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"expires_in\":1.5}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"expires_in\":99999999999999999999}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"expires_in\":true}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"scope\":\"read\\twrite\"}",
                "{\"access_token\":\"sentinel-access\",\"token_type\":\"Bearer\",\"error\":\"invalid_client\"}",
                "sentinel-malformed"}) {
            assertThatThrownBy(()->codec.decode(200,bytes(json))).hasMessage("OAUTH_TOKEN_RESPONSE_INVALID")
                    .hasNoCause().satisfies(error->assertThat(error.toString()).doesNotContain("sentinel"));
        }
        assertThatThrownBy(()->codec.decode(200,new byte[256*1024+1])).hasMessage("OAUTH_TOKEN_RESPONSE_INVALID");
    }

    @Test
    void exposesOnlyAnAllowlistedProviderErrorCode() {
        var response=(OAuthTokenResponse.Failure)codec.decode(400,bytes("""
                {"error":"invalid_grant","error_description":"sentinel-secret","error_uri":"https://example.com/?secret=sentinel"}
                """));
        assertThat(response.error()).isEqualTo(OAuthTokenResponse.Error.INVALID_GRANT);
        assertThat(response.toString()).doesNotContain("sentinel");
    }

    private byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
}
