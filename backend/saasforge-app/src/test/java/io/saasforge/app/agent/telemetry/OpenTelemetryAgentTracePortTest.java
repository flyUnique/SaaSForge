package io.saasforge.app.agent.telemetry;

import io.saasforge.agent.port.AgentTraceAttributes;
import io.saasforge.agent.port.AgentTraceScope;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenTelemetryAgentTracePortTest {

    @Test
    void startAppliesOnlySafeAttributesAndClosesSpanOnce() {
        Tracer tracer = mock(Tracer.class);
        SpanBuilder spanBuilder = mock(SpanBuilder.class);
        Span span = mock(Span.class);
        Scope scope = mock(Scope.class);
        when(tracer.spanBuilder("model.turn")).thenReturn(spanBuilder);
        when(spanBuilder.startSpan()).thenReturn(span);
        when(span.setAttribute(anyString(), anyString())).thenReturn(span);
        when(span.setStatus(any(StatusCode.class))).thenReturn(span);
        when(span.makeCurrent()).thenReturn(scope);

        OpenTelemetryAgentTracePort port = new OpenTelemetryAgentTracePort(tracer);
        AgentTraceScope traceScope = port.start(" model.turn ", new AgentTraceAttributes(
                22L,
                11L,
                "trace-1",
                "4001",
                "2001",
                null,
                "gpt-test",
                null,
                null
        ));

        traceScope.succeed();
        traceScope.fail("AGENT_SHOULD_NOT_OVERRIDE_SUCCESS");
        traceScope.close();
        traceScope.close();

        verify(tracer).spanBuilder("model.turn");
        verify(span).setAttribute("saasforge.agent.app_id", "22");
        verify(span).setAttribute("saasforge.agent.tenant_id", "11");
        verify(span).setAttribute("saasforge.trace_id", "trace-1");
        verify(span).setAttribute("saasforge.agent.run_id", "4001");
        verify(span).setAttribute("saasforge.agent.thread_id", "2001");
        verify(span).setAttribute("saasforge.agent.model_profile", "gpt-test");
        verify(span, never()).setAttribute(eq("saasforge.agent.failure_code"), anyString());
        verify(span, never()).setAttribute(anyString(), eq("secret-payload"));
        verify(span).setStatus(StatusCode.OK);
        verify(span, never()).setStatus(StatusCode.ERROR);
        verify(scope, times(1)).close();
        verify(span, times(1)).end();
    }

    @Test
    void failRecordsTrimmedSafeCodeOnce() {
        Tracer tracer = mock(Tracer.class);
        SpanBuilder spanBuilder = mock(SpanBuilder.class);
        Span span = mock(Span.class);
        Scope scope = mock(Scope.class);
        when(tracer.spanBuilder("tool.call")).thenReturn(spanBuilder);
        when(spanBuilder.startSpan()).thenReturn(span);
        when(span.setAttribute(anyString(), anyString())).thenReturn(span);
        when(span.setStatus(any(StatusCode.class))).thenReturn(span);
        when(span.makeCurrent()).thenReturn(scope);

        OpenTelemetryAgentTracePort port = new OpenTelemetryAgentTracePort(tracer);
        AgentTraceScope traceScope = port.start("tool.call", new AgentTraceAttributes(
                22L,
                11L,
                "trace-1",
                "4001",
                "2001",
                null,
                null,
                "platform.todo.create",
                null
        ));

        traceScope.fail(" AGENT_TOOL_REJECTED ");
        traceScope.succeed();
        traceScope.close();

        verify(span).setAttribute("saasforge.agent.failure_code", "AGENT_TOOL_REJECTED");
        verify(span).setStatus(StatusCode.ERROR);
        verify(span, never()).setStatus(StatusCode.OK);
        verify(scope, times(1)).close();
        verify(span, times(1)).end();
    }
}
