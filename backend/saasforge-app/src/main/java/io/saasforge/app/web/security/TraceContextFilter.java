package io.saasforge.app.web.security;

import io.saasforge.app.web.support.ClientRequestAttributes;
import io.saasforge.app.web.support.RequestLogPaths;
import io.saasforge.security.TraceContext;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

public class TraceContextFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TraceContextFilter.class);
    private static final String TRACEPARENT_HEADER = "traceparent";
    private static final long NANOS_PER_MILLISECOND = 1_000_000L;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        long startedAt = System.nanoTime();
        TraceIds trace = resolveTrace(request);
        TraceContext.setTrace(trace.traceId(), trace.spanId());
        Throwable failure = null;
        try {
            filterChain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException | Error ex) {
            failure = ex;
            throw ex;
        } finally {
            logRequestCompletion(request, response, startedAt, failure);
            TraceContext.clear();
        }
    }

    private void logRequestCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            long startedAt,
            Throwable failure
    ) {
        int status = response.getStatus();
        if (failure != null && status < HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
            status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        }
        long durationMs = Math.max(0L, (System.nanoTime() - startedAt) / NANOS_PER_MILLISECOND);
        String method = request.getMethod() == null ? "UNKNOWN" : request.getMethod();
        String path = RequestLogPaths.withoutShareTokens(request.getRequestURI());
        String traceId = TraceContext.getTraceId().orElse("");
        String clientIp = ClientRequestAttributes.sourceIp(request);
        if (status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR || failure != null) {
            String failureType = failure == null ? "" : failure.getClass().getSimpleName();
            log.warn(
                    "httpRequest method={} path={} status={} durationMs={} traceId={} clientIp={} failure={}",
                    method,
                    path,
                    status,
                    durationMs,
                    traceId,
                    clientIp,
                    failureType
            );
            return;
        }
        log.info(
                "httpRequest method={} path={} status={} durationMs={} traceId={} clientIp={}",
                method,
                path,
                status,
                durationMs,
                traceId,
                clientIp
        );
    }

    private TraceIds resolveTrace(HttpServletRequest request) {
        SpanContext spanContext = Span.current().getSpanContext();
        if (spanContext.isValid()) {
            return new TraceIds(spanContext.getTraceId(), spanContext.getSpanId());
        }
        return TraceContext.traceIdFromTraceparent(request.getHeader(TRACEPARENT_HEADER))
                .map(traceId -> new TraceIds(traceId, null))
                .orElseGet(() -> new TraceIds(TraceContext.newTraceId(), null));
    }

    private record TraceIds(String traceId, String spanId) {
    }
}
