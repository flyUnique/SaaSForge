package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTriggerKey;

import java.util.List;
import java.util.Objects;

public record MessageEventRuleTestResult(
        boolean dryRun,
        boolean success,
        String status,
        String message,
        String ruleCode,
        MessageTriggerKey triggerKey,
        MessageEventRuleStatus ruleStatus,
        List<RenderedBindingPreview> renderedBindings,
        List<RecipientStrategyDiagnostic> recipientDiagnostics,
        Long requestId,
        List<MessageTestDeliverySummary> deliveries
) {

    public static final String STATUS_OK = "OK";
    public static final String STATUS_ACCEPTED = "ACCEPTED";
    public static final String STATUS_RULE_DISABLED = "RULE_DISABLED";
    public static final String STATUS_NO_MATCH = "NO_MATCH";
    public static final String STATUS_FAILED = "FAILED";

    public MessageEventRuleTestResult {
        Objects.requireNonNull(status, "status must not be null");
        renderedBindings = renderedBindings == null ? List.of() : List.copyOf(renderedBindings);
        recipientDiagnostics = recipientDiagnostics == null ? List.of() : List.copyOf(recipientDiagnostics);
        deliveries = deliveries == null ? List.of() : List.copyOf(deliveries);
    }

    public record RenderedBindingPreview(
            MessageChannel channel,
            String templateCode,
            Integer templateVersion,
            MessageContentFormat contentFormat,
            String subject,
            String body
    ) {
    }

    public record RecipientStrategyDiagnostic(
            String strategyType,
            String status,
            int resolvedCount,
            String detail
    ) {
    }

}
