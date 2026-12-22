package io.saasforge.im.port;

import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface ImOperationalQueryPort {
    enum ExecutionStatus { DISPATCH_ONLY, ASSOCIATED, ASSOCIATION_UNAVAILABLE, NOT_APPLICABLE }
    enum EmbeddingAssociation { NO_EXACT_USAGE_ASSOCIATION, NOT_APPLICABLE }
    enum MonetaryCostStatus { NOT_RECORDED }
    MessageDiagnostics message(ImScope scope, Long messageId, Long conversationId,
            ImMessageRole role, Long runId, long afterToolId, int limit);
    ConversationOverview conversation(ImScope scope, Long conversationId);

    record DispatchTrace(Long id, String state, int attempts, String failureCode, Instant queuedAt) {}
    record RunTrace(Long id, String status, String traceId, Instant queuedAt, Instant startedAt, Instant terminalAt) {}
    record DeliveryTrace(Long id, String state, int attempts, boolean unresolvedAcceptance,
            String failureCode, Instant createdAt, Instant terminalAt) {}
    record ToolTrace(Long id, String capabilityCode, int capabilityVersion, String status,
            Instant startedAt, Instant finishedAt) {}
    record ToolPage(List<ToolTrace> items, Long nextCursor) {
        public ToolPage { items = List.copyOf(items); }
    }
    record InvocationSummary(int total, int pending, int failed, int measured, int unknown, int knownZero) {}
    record UsageGroup(String unit, BigDecimal amount, long entryCount) {}
    record ReservationGroup(String status, String unit, BigDecimal reserved, BigDecimal consumed, long entryCount) {}
    record EmbeddingSummary(EmbeddingAssociation associationStatus, Integer measured, Integer pending,
            Integer failed, Integer unknown, Long promptTokens) {}
    record MessageDiagnostics(Long messageId, Long conversationId, ImMessageRole role,
            ExecutionStatus executionStatus, DispatchTrace dispatch, RunTrace run, DeliveryTrace delivery,
            ToolPage tools, InvocationSummary invocations, List<UsageGroup> settledUsage,
            List<ReservationGroup> reservations, EmbeddingSummary embedding, Long ttftMillis,
            MonetaryCostStatus monetaryCostStatus) {
        public MessageDiagnostics {
            settledUsage = List.copyOf(settledUsage);
            reservations = List.copyOf(reservations);
        }
    }
    record Count(String state, long count) {}
    record Latency(long observedCount, Long averageMillis, Long minimumMillis, Long maximumMillis) {}
    record RunOutcomes(long total, long succeeded, long failed, long cancelled, long expired,
            long unfinished) {
        public RunOutcomes {
            ImRules.require(total >= 0 && succeeded >= 0 && failed >= 0 && cancelled >= 0
                    && expired >= 0 && unfinished >= 0, "IM_OPERATION_COUNT_INVALID");
            ImRules.require(total == succeeded + failed + cancelled + expired + unfinished,
                    "IM_OPERATION_COUNT_INVALID");
        }
    }
    record ConversationOverview(Long conversationId, List<Count> dispatches, List<Count> deliveries,
            RunOutcomes runs, List<Count> currentFeedback, long feedbackRevisionCount, long handoffs,
            long dispatchAdmissionFailures, long deliveryRejections,
            long deliveryUnknownAcceptances, long failures,
            Latency queueLatency, Latency deliveryLatency, Latency ttft) {
        public ConversationOverview {
            dispatches = List.copyOf(dispatches);
            deliveries = List.copyOf(deliveries);
            currentFeedback = List.copyOf(currentFeedback);
        }
    }
}
