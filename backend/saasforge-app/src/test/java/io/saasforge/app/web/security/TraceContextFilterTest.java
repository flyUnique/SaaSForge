package io.saasforge.app.web.security;

import io.saasforge.security.TraceContext;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Scope;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class TraceContextFilterTest {

    private final TraceContextFilter filter = new TraceContextFilter();

    @AfterEach
    void tearDown() {
        TraceContext.clear();
        MDC.clear();
    }

    @Test
    void usesCurrentOtelSpanBeforeTraceparentHeader() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ping");
        request.addHeader(
                "traceparent",
                "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();
        AtomicReference<String> observedSpanId = new AtomicReference<>();

        SpanContext spanContext = SpanContext.create(
                "11111111111111111111111111111111",
                "2222222222222222",
                TraceFlags.getSampled(),
                TraceState.getDefault()
        );
        try (Scope ignored = Span.wrap(spanContext).makeCurrent()) {
            filter.doFilter(request, response, (servletRequest, servletResponse) -> {
                observedTraceId.set(TraceContext.currentTraceId());
                observedSpanId.set(TraceContext.getSpanId().orElse(null));
                assertThat(MDC.get("traceId")).isEqualTo("11111111111111111111111111111111");
                assertThat(MDC.get("spanId")).isEqualTo("2222222222222222");
            });
        }

        assertThat(observedTraceId).hasValue("11111111111111111111111111111111");
        assertThat(observedSpanId).hasValue("2222222222222222");
        assertThat(TraceContext.getTraceId()).isEmpty();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void fallsBackToTraceparentWhenNoOtelSpanIsCurrent() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ping");
        request.addHeader(
                "traceparent",
                "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            observedTraceId.set(TraceContext.currentTraceId());
            assertThat(TraceContext.getSpanId()).isEmpty();
            assertThat(MDC.get("traceId")).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
            assertThat(MDC.get("spanId")).isNull();
        });

        assertThat(observedTraceId).hasValue("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(TraceContext.getTraceId()).isEmpty();
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void logsApiRequestCompletionWithoutQueryString(CapturedOutput output) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ping");
        request.addHeader(
                "traceparent",
                "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01"
        );
        request.setQueryString("token=sensitive-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            ((MockHttpServletResponse) servletResponse).setStatus(204);
        });

        assertThat(output.getOut())
                .contains("httpRequest method=GET path=/api/v1/ping status=204")
                .contains("traceId=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                .doesNotContain("sensitive-token");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "/api/v1/public/share-links/share-secret/bi-dashboard/query,/api/v1/public/share-links/{token}/bi-dashboard/query,200",
            "/api/v1/report-shares/share-secret/viewer,/api/v1/report-shares/{token}/viewer,500"
    })
    void redactsPublicShareTokensWhileKeepingRouteAndStatus(String uri, String safeUri, int status,
            CapturedOutput output) throws ServletException, IOException {
        var request = new MockHttpServletRequest("POST", uri);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (servletRequest, servletResponse) -> response.setStatus(status));
        assertThat(output.getOut()).contains("path=" + safeUri + " status=" + status).doesNotContain("share-secret");
    }
}
