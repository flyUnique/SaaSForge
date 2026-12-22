package io.saasforge.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

class TraceContextTest {

    @AfterEach
    void tearDown() {
        TraceContext.clear();
        MDC.clear();
    }

    @Test
    void setTraceSynchronizesThreadLocalAndMdc() {
        TraceContext.setTrace(
                "11111111111111111111111111111111",
                "2222222222222222"
        );

        assertThat(TraceContext.currentTraceId()).isEqualTo("11111111111111111111111111111111");
        assertThat(TraceContext.getSpanId()).contains("2222222222222222");
        assertThat(MDC.get("traceId")).isEqualTo("11111111111111111111111111111111");
        assertThat(MDC.get("spanId")).isEqualTo("2222222222222222");
    }

    @Test
    void runWithTraceIdRestoresPreviousTraceAndClearsSpanIdForNestedWork() {
        TraceContext.setTrace(
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "bbbbbbbbbbbbbbbb"
        );

        TraceContext.runWithTraceId("cccccccccccccccccccccccccccccccc", () -> {
            assertThat(TraceContext.currentTraceId()).isEqualTo("cccccccccccccccccccccccccccccccc");
            assertThat(TraceContext.getSpanId()).isEmpty();
            assertThat(MDC.get("traceId")).isEqualTo("cccccccccccccccccccccccccccccccc");
            assertThat(MDC.get("spanId")).isNull();
        });

        assertThat(TraceContext.currentTraceId()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(TraceContext.getSpanId()).contains("bbbbbbbbbbbbbbbb");
        assertThat(MDC.get("traceId")).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(MDC.get("spanId")).isEqualTo("bbbbbbbbbbbbbbbb");
    }

    @Test
    void callWithTraceIdReturnsValueAndRestoresPreviousContext() {
        TraceContext.setTrace(
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "bbbbbbbbbbbbbbbb"
        );

        String result = TraceContext.callWithTraceId("cccccccccccccccccccccccccccccccc", () -> {
            assertThat(TraceContext.currentTraceId()).isEqualTo("cccccccccccccccccccccccccccccccc");
            assertThat(MDC.get("traceId")).isEqualTo("cccccccccccccccccccccccccccccccc");
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(TraceContext.currentTraceId()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(TraceContext.getSpanId()).contains("bbbbbbbbbbbbbbbb");
        assertThat(MDC.get("traceId")).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(MDC.get("spanId")).isEqualTo("bbbbbbbbbbbbbbbb");
    }

    @Test
    void clearRemovesThreadLocalAndMdcValues() {
        TraceContext.setTrace("11111111111111111111111111111111", "2222222222222222");

        TraceContext.clear();

        assertThat(TraceContext.getTraceId()).isEmpty();
        assertThat(TraceContext.getSpanId()).isEmpty();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }
}
