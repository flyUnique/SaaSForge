package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.oauth.model.OAuthCallbackParameters;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthBrowserContractsTest {
    private static final String STATE = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

    @Test void proofAndStateHaveAtLeast256BitsAndPkceUsesTheRfc7636S256Vector() {
        String state=OAuthProofs.random(); String proof=OAuthProofs.random();
        assertThat(Base64.getUrlDecoder().decode(state)).hasSizeGreaterThanOrEqualTo(32);
        assertThat(proof).isNotEqualTo(state);
        assertThat(OAuthProofs.matches(OAuthProofs.digest(proof),proof)).isTrue();
        assertThat(OAuthProofs.matches(OAuthProofs.digest(proof),state)).isFalse();
        assertThat(OAuthProofs.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
                .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
        assertThatThrownBy(()->OAuthProofs.requireOpaque("short")).hasMessageContaining("OAUTH_PROOF_INVALID");
    }

    @Test void callbackParametersAreStrictAndNeverExposeCodesStateOrProviderDescriptions() {
        var values=Map.of("state",List.of(STATE),"code",List.of("synthetic-one-time-code"),"iss",List.of("https://issuer.example"));
        var callback=OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.QUERY,values,Map.of());
        assertThat(callback.code()).isEqualTo("synthetic-one-time-code");
        assertThat(callback.issuer()).isEqualTo("https://issuer.example");
        assertThat(callback.toString()).doesNotContain(STATE,"synthetic-one-time-code");
        var denied=OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.FORM_POST,Map.of(),Map.of("state",List.of(STATE),
                "error",List.of("access_denied"),"error_description",List.of("private-provider-description")));
        assertThat(denied.errorCode()).isEqualTo("OAUTH_ACCESS_DENIED");
        assertThat(denied.toString()).doesNotContain("private-provider-description");
    }

    @Test void ambiguousMixedAndDuplicateCallbacksCannotBecomeCandidates() {
        var mode=OAuthClientConfiguration.ResponseMode.QUERY;
        for(var query:List.of(
                Map.of("state",List.of(STATE),"code",List.of("one","two")),
                Map.of("state",List.of(STATE),"code",List.of("one"),"error",List.of("access_denied")),
                Map.of("state",List.of(STATE),"access_token",List.of("long-lived-token")),
                Map.of("state",List.of(STATE)),
                Map.of("state",List.of(STATE),"code",List.of("bad\ncode")))) {
            assertThatThrownBy(()->OAuthCallbackParameters.from(mode,query,Map.of()))
                    .hasMessage("OAUTH_CALLBACK_PARAMETERS_INVALID").hasCause(null);
        }
        assertThatThrownBy(()->OAuthCallbackParameters.from(OAuthClientConfiguration.ResponseMode.FORM_POST,
                Map.of("state",List.of(STATE)),Map.of("state",List.of(STATE),"code",List.of("one"))))
                .hasMessage("OAUTH_CALLBACK_PARAMETERS_INVALID");
    }
}
