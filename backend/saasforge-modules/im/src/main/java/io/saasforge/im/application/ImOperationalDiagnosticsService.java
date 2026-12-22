package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImOperationalQueryPort;
import io.saasforge.im.port.ImOperationsMetricsPort;
import io.saasforge.security.SecurityContext;
import java.time.Duration;

public final class ImOperationalDiagnosticsService {
    private final ImAuthorizationPort authorization;
    private final ImMessageService messages;
    private final ImAccess access;
    private final ImOperationalQueryPort queries;
    private final ImOperationsMetricsPort metrics;

    public ImOperationalDiagnosticsService(ImAuthorizationPort authorization, ImMessageService messages,
            ImAccess access, ImOperationalQueryPort queries, ImOperationsMetricsPort metrics) {
        this.authorization = authorization;
        this.messages = messages;
        this.access = access;
        this.queries = queries;
        this.metrics = metrics;
    }

    public ImOperationalQueryPort.MessageDiagnostics message(
            SecurityContext context, Long messageId, long afterToolId, int limit) {
        long started = System.nanoTime();
        boolean success = false;
        try {
            authorization.requireDiagnosticRead(context);
            var visible = messages.get(context, messageId);
            authorization.requireDiagnosticRead(context);
            ImRules.require(afterToolId >= 0, "IM_INVALID_CURSOR");
            var result = queries.message(ImActor.from(context).scope(), visible.id(), visible.conversationId(),
                    visible.role(), visible.runId(), afterToolId, ImRules.limit(limit));
            success = true;
            return result;
        } finally {
            metrics.diagnostic(ImOperationsMetricsPort.QueryKind.MESSAGE, success,
                    Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
        }
    }

    public ImOperationalQueryPort.ConversationOverview conversation(SecurityContext context, Long conversationId) {
        long started = System.nanoTime();
        boolean success = false;
        try {
            authorization.requireDiagnosticRead(context);
            ImActor actor = ImActor.from(context);
            access.requireHandler(context, actor, conversationId);
            authorization.requireDiagnosticRead(context);
            var result = queries.conversation(actor.scope(), conversationId);
            success = true;
            return result;
        } finally {
            metrics.diagnostic(ImOperationsMetricsPort.QueryKind.CONVERSATION, success,
                    Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
        }
    }
}
