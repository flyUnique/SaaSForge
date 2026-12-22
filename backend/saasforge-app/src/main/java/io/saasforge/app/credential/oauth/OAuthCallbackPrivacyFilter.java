package io.saasforge.app.credential.oauth;

import io.opentelemetry.api.trace.Span;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Applies also on parser/authentication errors. Proxy and agent capture policy remains an operator prerequisite. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public final class OAuthCallbackPrivacyFilter extends OncePerRequestFilter {
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().substring(request.getContextPath().length()).startsWith("/api/v1/credential-oauth/");
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        OAuthBrowserResponses.headers().forEach((name,values) -> response.setHeader(name,values.getFirst()));
        var span = Span.current();
        try { chain.doFilter(request,response); }
        finally {
            String path = request.getRequestURI();
            span.setAttribute("url.full", path); span.setAttribute("url.query", "[REDACTED]");
            span.setAttribute("http.url", path); span.setAttribute("http.target", path);
            span.setAttribute("http.request.body", "[REDACTED]"); span.setAttribute("http.response.header.location", "[REDACTED]");
            span.setAttribute("http.request.header.authorization", "[REDACTED]");
            span.setAttribute("http.request.header.cookie", "[REDACTED]"); span.setAttribute("http.response.header.set_cookie", "[REDACTED]");
        }
    }
}
