package io.saasforge.app.agent.telemetry;

import io.saasforge.agent.port.AgentTraceAttributes;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.AgentTraceScope;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class OpenTelemetryAgentTracePort implements AgentTracePort {

    private final Tracer tracer;

    public OpenTelemetryAgentTracePort(Tracer tracer) {
        this.tracer = Objects.requireNonNull(tracer, "tracer must not be null");
    }

    @Override
    public AgentTraceScope start(String operation, AgentTraceAttributes attributes) {
        if (operation == null || operation.isBlank()) {
            throw new IllegalArgumentException("operation must not be blank");
        }
        AgentTraceAttributes requiredAttributes = Objects.requireNonNull(attributes, "attributes must not be null");
        Span span = tracer.spanBuilder(operation.trim()).startSpan();
        applyAttributes(span, requiredAttributes);
        Scope scope = span.makeCurrent();
        return new OpenTelemetryAgentTraceScope(span, scope);
    }

    private static void applyAttributes(Span span, AgentTraceAttributes attributes) {
        span.setAttribute("saasforge.agent.app_id", attributes.appId().toString());
        span.setAttribute("saasforge.agent.tenant_id", attributes.tenantId().toString());
        set(span, "saasforge.trace_id", attributes.traceId());
        set(span, "saasforge.agent.run_id", attributes.runId());
        set(span, "saasforge.agent.thread_id", attributes.threadId());
        set(span, "saasforge.agent.model_provider", attributes.modelProviderCode());
        set(span, "saasforge.agent.model_profile", attributes.modelProfileCode());
        set(span, "saasforge.agent.capability", attributes.capabilityCode());
        set(span, "saasforge.agent.safe_code", attributes.safeCode());
    }

    private static void set(Span span, String key, String value) {
        if (value != null) {
            span.setAttribute(key, value);
        }
    }

    private static final class OpenTelemetryAgentTraceScope implements AgentTraceScope {

        private final Span span;
        private final Scope scope;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean completed = new AtomicBoolean();

        private OpenTelemetryAgentTraceScope(Span span, Scope scope) {
            this.span = span;
            this.scope = scope;
        }

        @Override
        public void succeed() {
            if (completed.compareAndSet(false, true)) {
                span.setStatus(StatusCode.OK);
            }
        }

        @Override
        public void fail(String safeCode) {
            if (safeCode == null || safeCode.isBlank()) {
                throw new IllegalArgumentException("safeCode must not be blank");
            }
            if (completed.compareAndSet(false, true)) {
                span.setAttribute("saasforge.agent.failure_code", safeCode.trim());
                span.setStatus(StatusCode.ERROR);
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                scope.close();
                span.end();
            }
        }
    }
}
