package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthClientConfigurationTest {
    @Test
    void acceptsExplicitClientCredentialsAndAuthorizationCodePolicies() {
        assertThatCode(()->configuration(OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS,
                CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"https://issuer.example/token",null,null,Map.of())).doesNotThrowAnyException();
        assertThatCode(()->configuration(OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE,
                CredentialMaterial.ClientAuthentication.NONE,"https://issuer.example/token","https://issuer.example/authorize",
                "https://platform.example/api/v1/credential-oauth/callback/11",Map.of("access_type","offline","prompt","consent")))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUnboundNetworkTargetsUnsupportedGrantsAndReservedAuthorizationOverrides() {
        for(String endpoint:new String[]{"http://issuer.example/token","https://user:password@issuer.example/token",
                "https://issuer.example/token?client_secret=sentinel","https://issuer.example/token#fragment"}) {
            assertThatThrownBy(()->configuration(OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS,
                    CredentialMaterial.ClientAuthentication.CLIENT_SECRET_POST,endpoint,null,null,Map.of())).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(()->configuration(OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS,
                CredentialMaterial.ClientAuthentication.NONE,"https://issuer.example/token",null,null,Map.of()))
                .hasMessageContaining("OAUTH_CLIENT_AUTHENTICATION_REQUIRED");
        assertThatThrownBy(()->configuration(OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE,
                CredentialMaterial.ClientAuthentication.NONE,"https://issuer.example/token",null,null,Map.of()))
                .hasMessageContaining("OAUTH_AUTHORIZATION_ENDPOINT_REQUIRED");
        for(String key:new String[]{"state","client_id","redirect_uri","scope","code_challenge","request_uri","client_secret"}) {
            assertThatThrownBy(()->configuration(OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE,
                    CredentialMaterial.ClientAuthentication.NONE,"https://issuer.example/token","https://issuer.example/authorize",
                    "https://platform.example/api/v1/credential-oauth/callback/11",Map.of(key,"sentinel")))
                    .hasMessageContaining("OAUTH_AUTHORIZATION_PARAMETERS_INVALID");
        }
    }

    private OAuthClientConfiguration configuration(OAuthClientConfiguration.GrantType grant,CredentialMaterial.ClientAuthentication mode,
            String token,String authorization,String redirect,Map<String,String> extras) {
        return new OAuthClientConfiguration(URI.create("https://issuer.example"),"client-id",grant,mode,
                new OAuthClientConfiguration.Endpoints(authorization==null?null:URI.create(authorization),URI.create(token),null,
                        redirect==null?null:URI.create(redirect)),Set.of("read"),Set.of(),
                new OAuthClientConfiguration.TokenPolicy(null,10,64*1024,null,false,false),
                new OAuthClientConfiguration.AuthorizationPolicy(OAuthClientConfiguration.ResponseMode.QUERY,false,
                        OAuthClientConfiguration.AudienceParameter.NONE,null,extras));
    }
}
