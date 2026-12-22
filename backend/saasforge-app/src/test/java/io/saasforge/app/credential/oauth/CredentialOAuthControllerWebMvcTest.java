package io.saasforge.app.credential.oauth;

import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import io.saasforge.credential.core.service.OAuthAuthorizationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import io.saasforge.app.web.security.PublicApi;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CredentialOAuthControllerWebMvcTest {
    private final OAuthAuthorizationService authorization=mock(OAuthAuthorizationService.class);
    private final Instant now=Instant.parse("2026-11-06T00:00:00Z");
    private final OAuthBrowserPolicy policy=new OAuthBrowserPolicy(URI.create("https://console.example"),true);
    private final org.springframework.test.web.servlet.MockMvc mvc=MockMvcBuilders.standaloneSetup(
            new CredentialOAuthPublicController(authorization,policy,Clock.fixed(now,ZoneOffset.UTC))).build();

    @Test void callbackSetsCandidateCookieAndRedirectsWithoutExposingCodeOrProof() throws Exception {
        var state=OAuthProofs.random(); var proof=OAuthProofs.random();
        when(authorization.receiveCallback(eq(7L),any())).thenReturn(new OAuthAuthorizationService.CallbackReceived(8L,policy.completionUri(8L),proof,now.plusSeconds(60)));
        var result=mvc.perform(get("/api/v1/credential-oauth/callback/7").secure(true).queryParam("state",state).queryParam("code","synthetic-code"))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location",policy.completionUri(8L).toString()))
                .andExpect(header().string("Cache-Control","no-store")).andReturn();
        String cookie=result.getResponse().getHeader("Set-Cookie");
        assertThat(cookie).contains("__Host-credential-oauth-callback-8="+proof,"Secure","HttpOnly","SameSite=Lax","Path=/","Max-Age=60").doesNotContain("Domain");
        assertThat(result.getResponse().getContentAsString()).doesNotContain(proof,"synthetic-code",state);
        assertThat(result.getResponse().getHeader("Location")).doesNotContain(proof,"synthetic-code",state);
    }

    @Test void formPostRejectsMixedQueryAndDuplicateFieldsWithoutCallingTheService() throws Exception {
        mvc.perform(post("/api/v1/credential-oauth/callback/7").secure(true).contentType("application/x-www-form-urlencoded")
                .queryParam("state",OAuthProofs.random()).content("code=a&state="+OAuthProofs.random())).andExpect(status().isSeeOther());
        mvc.perform(post("/api/v1/credential-oauth/callback/7").secure(true).contentType("application/x-www-form-urlencoded")
                .content("code=a&code=b&state="+OAuthProofs.random())).andExpect(status().isSeeOther());
        verifyNoInteractions(authorization);
    }

    @Test void validFormPostUsesTheSameCandidateOnly303AndNeverRequiresTheLaxInitiationCookieOnPost() throws Exception {
        String proof=OAuthProofs.random();
        when(authorization.receiveCallback(eq(7L),any())).thenReturn(new OAuthAuthorizationService.CallbackReceived(8L,policy.completionUri(8L),proof,now.plusSeconds(60)));
        mvc.perform(post("/api/v1/credential-oauth/callback/7").secure(true).contentType("application/x-www-form-urlencoded")
                .content("code=synthetic&state="+OAuthProofs.random())).andExpect(status().isSeeOther()).andExpect(header().exists("Set-Cookie"));
        verify(authorization).receiveCallback(eq(7L),argThat(p->p.responseMode()==io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.ResponseMode.FORM_POST));
    }

    @Test void guessedCompletionDoesNotClearCookiesAndDuplicateProofCookiesCannotAuthorize() throws Exception {
        when(authorization.complete(8L,null,null)).thenReturn(new OAuthAuthorizationService.Completed(policy.resultUri(),"OAUTH_BROWSER_MISMATCH",false));
        mvc.perform(get("/api/v1/credential-oauth/authorizations/8/complete").secure(true)
                .cookie(new Cookie("__Host-credential-oauth-init-8","a"),new Cookie("__Host-credential-oauth-init-8","b")))
                .andExpect(status().isSeeOther()).andExpect(header().doesNotExist("Set-Cookie"));
        verify(authorization).complete(8L,null,null);
    }

    @Test void acceptedCompletionClearsBothHostCookiesAndResultHasNoExternalResources() throws Exception {
        String initial=OAuthProofs.random(), candidate=OAuthProofs.random();
        when(authorization.complete(8L,initial,candidate)).thenReturn(new OAuthAuthorizationService.Completed(policy.resultUri(),null,true));
        var result=mvc.perform(get("/api/v1/credential-oauth/authorizations/8/complete").secure(true)
                .cookie(new Cookie("__Host-credential-oauth-init-8",initial),new Cookie("__Host-credential-oauth-callback-8",candidate)))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location",policy.resultUri().toString())).andReturn();
        assertThat(result.getResponse().getHeaders("Set-Cookie")).hasSize(2).allSatisfy(cookie->assertThat(cookie).contains("Max-Age=0","Secure","HttpOnly","Path=/","SameSite=Lax"));
        mvc.perform(get("/api/v1/credential-oauth/result").secure(true)).andExpect(status().isOk())
                .andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("<script"))));
    }

    @Test void onlyTheFourProtocolHandlersArePublicAndManagementIsNotPublic() {
        var methods=Arrays.stream(CredentialOAuthPublicController.class.getDeclaredMethods()).filter(m->m.isAnnotationPresent(PublicApi.class)).toList();
        assertThat(methods).hasSize(4);
        Set<String> names=methods.stream().map(java.lang.reflect.Method::getName).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("queryCallback","formCallback","complete","result");
        assertThat(CredentialOAuthController.class.isAnnotationPresent(PublicApi.class)).isFalse();
    }
}
