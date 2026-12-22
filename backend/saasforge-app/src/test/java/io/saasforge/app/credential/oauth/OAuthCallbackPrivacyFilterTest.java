package io.saasforge.app.credential.oauth;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OAuthCallbackPrivacyFilterTest {
    @Test void protocolFailuresKeepPrivateHeadersAndScrubServerSpanUrlsEvenWhenTheHandlerThrows() throws Exception {
        var request=new MockHttpServletRequest("GET","/api/v1/credential-oauth/callback/7");
        request.setQueryString("code=synthetic-secret&state=synthetic-state");
        var response=new MockHttpServletResponse(); var span=mock(Span.class,CALLS_REAL_METHODS);
        try (var ignored=Context.current().with(span).makeCurrent()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(()->new OAuthCallbackPrivacyFilter().doFilter(request,response,(req,res)->{
                throw new IllegalArgumentException("safe failure");
            })).hasMessage("safe failure");
        }
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        verify(span).setAttribute("url.full",request.getRequestURI());
        verify(span).setAttribute("url.query","[REDACTED]");
        verify(span).setAttribute("http.target",request.getRequestURI());
        verify(span).setAttribute("http.request.body","[REDACTED]");
    }
}
