package io.saasforge.event.action;

import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultActionTriggerPublisherTest {

    private static final String ACTION_CODE = "workflow.node.submit";
    private static final String TRACE_ID = "11111111111111111111111111111111";

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-15T00:00:00Z"), ZoneOffset.UTC);

    @ParameterizedTest(name = "rejects invalid envelope {0}")
    @MethodSource("invalidEnvelopes")
    void rejectsInvalidEnvelopeInvariant(
            String fieldName,
            Supplier<ActionTriggerEnvelope> envelopeSupplier
    ) {
        assertThatThrownBy(envelopeSupplier::get)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fieldName);
    }

    @ParameterizedTest(name = "rejects invalid publisher business reference {0}")
    @MethodSource("invalidBusinessReferences")
    void rejectsInvalidBusinessReferenceWhenPublishing(
            String fieldName,
            String bizType,
            String bizId
    ) {
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                bizType,
                bizId,
                Map.of("nodeKey", "kyc"),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fieldName);
    }

    @Test
    void rejectsUnregisteredAction() {
        ActionTriggerPublisher publisher = publisher(new DefaultActionCatalog(List.of()), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of(),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unregistered action")
                .hasMessageContaining(ACTION_CODE);
    }

    @Test
    void rejectsUnknownPayloadKey() {
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc", "unexpected", "value"),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown payload field")
                .hasMessageContaining("unexpected");
    }

    @Test
    void rejectsMissingRequiredPayloadField() {
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of(),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required payload field")
                .hasMessageContaining("nodeKey");
    }

    @Test
    void rejectsNullRequiredPayloadField() {
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of());
        Map<String, Object> payload = new HashMap<>();
        payload.put("nodeKey", null);

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                payload,
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required payload field")
                .hasMessageContaining("nodeKey");
    }

    @Test
    void rejectsSensitivePayloadField() {
        EventFieldDefinition nodeKey = field("nodeKey", EventFieldType.STRING, true, false);
        EventFieldDefinition bankAccount = field("bankAccount", EventFieldType.STRING, false, true);
        ActionTriggerPublisher publisher = publisher(catalogWithAction(Map.of(
                nodeKey.fieldName(), nodeKey,
                bankAccount.fieldName(), bankAccount
        )), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc", "bankAccount", "secret-account"),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive payload field")
                .hasMessageContaining("bankAccount")
                .hasMessageNotContaining("secret-account");
    }

    @ParameterizedTest(name = "rejects value {1} for {0}")
    @MethodSource("invalidTypedPayloads")
    void rejectsPayloadValueThatDoesNotMatchDeclaredType(
            EventFieldType fieldType,
            Object invalidValue
    ) {
        EventFieldDefinition value = field("value", fieldType, true, false);
        ActionTriggerPublisher publisher = publisher(catalogWithAction(Map.of("value", value)), List.of());

        assertThatThrownBy(() -> publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("value", invalidValue),
                EventContext.empty()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("payload field type mismatch")
                .hasMessageContaining("value")
                .hasMessageContaining(fieldType.name());
    }

    @Test
    void acceptsEveryDeclaredPayloadType() {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("stringValue", field("stringValue", EventFieldType.STRING, true, false));
        fields.put("longIdValue", field("longIdValue", EventFieldType.LONG_ID, true, false));
        fields.put("decimalValue", field("decimalValue", EventFieldType.DECIMAL, true, false));
        fields.put("booleanValue", field("booleanValue", EventFieldType.BOOLEAN, true, false));
        fields.put("dateValue", field("dateValue", EventFieldType.DATE, true, false));
        fields.put("datetimeValue", field("datetimeValue", EventFieldType.DATETIME, true, false));
        fields.put("enumValue", field("enumValue", EventFieldType.ENUM, true, false));
        ActionTriggerPublisher publisher = publisher(catalogWithAction(fields), List.of());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stringValue", "value");
        payload.put("longIdValue", 1001L);
        payload.put("decimalValue", new BigDecimal("12.50"));
        payload.put("booleanValue", true);
        payload.put("dateValue", LocalDate.parse("2026-07-15"));
        payload.put("datetimeValue", Instant.parse("2026-07-15T00:00:00Z"));
        payload.put("enumValue", "SUBMITTED");

        ActionTriggerEnvelope envelope = publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                payload,
                EventContext.empty()
        );

        assertThat(envelope.payload()).containsExactlyInAnyOrderEntriesOf(payload);
    }

    @Test
    void createsImmutableEnvelopeWithCopiedContextAndCurrentTrace() {
        RecordingActionListener listener = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(listener));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("nodeKey", "kyc");

        TraceContext.setTraceId(TRACE_ID);
        ActionTriggerEnvelope envelope;
        try {
            envelope = publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    payload,
                    new EventContext(Map.of("tenantId", "1", "traceId", "client-value"))
            );
        } finally {
            TraceContext.clear();
        }
        payload.put("nodeKey", "changed");

        assertThat(envelope.triggerId()).isEqualTo("trigger-1");
        assertThat(envelope.actionCode()).isEqualTo(ACTION_CODE);
        assertThat(envelope.outcome()).isEqualTo(ActionOutcome.SUCCEEDED);
        assertThat(envelope.schemaVersion()).isEqualTo(1);
        assertThat(envelope.bizType()).isEqualTo("workflow_node");
        assertThat(envelope.bizId()).isEqualTo("1001");
        assertThat(envelope.occurredAt()).isEqualTo(clock.instant());
        assertThat(envelope.payload()).containsExactly(Map.entry("nodeKey", "kyc"));
        assertThat(envelope.context())
                .containsEntry("tenantId", "1")
                .containsEntry("traceId", TRACE_ID);
        assertThat(listener.receivedTraceIds()).containsExactly(TRACE_ID);
        assertThatThrownBy(() -> envelope.payload().put("another", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> envelope.context().put("another", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void dispatchesOnlyAfterCommit() {
        RecordingActionListener listener = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(listener));
        TransactionSynchronizationManager.initSynchronization();
        try {
            ActionTriggerEnvelope envelope = publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    Map.of("nodeKey", "kyc"),
                    EventContext.empty()
            );

            assertThat(listener.received()).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCommit();
            assertThat(listener.received()).containsExactly(envelope);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotDispatchWhenTransactionRollsBack() {
        RecordingActionListener listener = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(listener));
        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    Map.of("nodeKey", "kyc"),
                    EventContext.empty()
            );

            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

            assertThat(listener.received()).isEmpty();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void dispatchesExactAndWildcardListenersWithoutTransaction() {
        RecordingActionListener exact = new RecordingActionListener(ACTION_CODE);
        RecordingActionListener wildcard = new RecordingActionListener(ActionTriggerListener.WILDCARD_ACTION_CODE);
        RecordingActionListener unrelated = new RecordingActionListener("payment.capture.confirm");
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(exact, wildcard, unrelated));

        ActionTriggerEnvelope envelope = publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc"),
                EventContext.empty()
        );

        assertThat(exact.received()).containsExactly(envelope);
        assertThat(wildcard.received()).containsExactly(envelope);
        assertThat(unrelated.received()).isEmpty();
    }

    @Test
    void dispatchesExactListenersBeforeWildcardListeners() {
        List<String> dispatchOrder = new ArrayList<>();
        ActionTriggerListener wildcard = orderedListener(
                "wildcard-listener",
                ActionTriggerListener.WILDCARD_ACTION_CODE,
                dispatchOrder
        );
        ActionTriggerListener exact = orderedListener("exact-listener", ACTION_CODE, dispatchOrder);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(wildcard, exact));

        publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc"),
                EventContext.empty()
        );

        assertThat(dispatchOrder).containsExactly("exact-listener", "wildcard-listener");
    }

    @ParameterizedTest(name = "rejects invalid listener metadata {0}")
    @MethodSource("invalidListeners")
    void rejectsInvalidListenerMetadata(
            String fieldName,
            ActionTriggerListener listener
    ) {
        assertThatThrownBy(() -> publisher(catalogWithSubmitAction(), List.of(listener)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fieldName);
    }

    @Test
    void resolvesListenerActionCodesOnlyWhileBuildingIndex() {
        CountingActionListener exact = new CountingActionListener(ACTION_CODE);
        CountingActionListener wildcard = new CountingActionListener(ActionTriggerListener.WILDCARD_ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(exact, wildcard));
        int exactCalls = exact.actionCodeCalls();
        int wildcardCalls = wildcard.actionCodeCalls();

        publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc"),
                EventContext.empty()
        );
        publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1002",
                Map.of("nodeKey", "profile"),
                EventContext.empty()
        );

        assertThat(exact.actionCodeCalls()).isEqualTo(exactCalls);
        assertThat(wildcard.actionCodeCalls()).isEqualTo(wildcardCalls);
        assertThat(exact.received()).hasSize(2);
        assertThat(wildcard.received()).hasSize(2);
    }

    @Test
    void listenerFailureDoesNotPreventRemainingAfterCommitListeners() {
        RecordingActionListener failing = RecordingActionListener.failing(ACTION_CODE);
        RecordingActionListener healthy = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(failing, healthy));
        Logger logger = Logger.getLogger(DefaultActionTriggerPublisher.class.getName());
        boolean useParentHandlers = logger.getUseParentHandlers();
        logger.setUseParentHandlers(false);
        try {
            publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    Map.of("nodeKey", "kyc"),
                    EventContext.empty()
            );
        } finally {
            logger.setUseParentHandlers(useParentHandlers);
        }

        assertThat(healthy.received()).hasSize(1);
    }

    @Test
    void recordsActionTriggerListenerMetricsForSuccessAndFailure() {
        RecordingActionListener failing = RecordingActionListener.failing(ACTION_CODE);
        RecordingActionListener healthy = new RecordingActionListener(ACTION_CODE);
        RecordingEventMetrics metrics = new RecordingEventMetrics();
        ActionTriggerPublisher publisher = new DefaultActionTriggerPublisher(
                catalogWithSubmitAction(),
                List.of(failing, healthy),
                () -> "trigger-1",
                clock,
                metrics
        );

        publisher.publishSucceeded(
                ACTION_CODE,
                1,
                "workflow_node",
                "1001",
                Map.of("nodeKey", "kyc"),
                EventContext.empty()
        );

        assertThat(metrics.listenerOutcomes).containsExactly(
                ACTION_CODE + ":failing-action-listener:SYNC_AFTER_COMMIT:failure",
                ACTION_CODE + ":recording-action-listener:SYNC_AFTER_COMMIT:success"
        );
    }

    @Test
    void dispatchesEveryListenerWithEnvelopeTraceAfterCommit() {
        RecordingActionListener first = new RecordingActionListener(ACTION_CODE);
        RecordingActionListener second = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(first, second));
        TransactionSynchronizationManager.initSynchronization();
        try {
            TraceContext.setTraceId(TRACE_ID);
            try {
                publisher.publishSucceeded(
                        ACTION_CODE,
                        1,
                        "workflow_node",
                        "1001",
                        Map.of("nodeKey", "kyc"),
                        EventContext.empty()
                );
            } finally {
                TraceContext.clear();
            }

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(first.receivedTraceIds()).containsExactly(TRACE_ID);
            assertThat(second.receivedTraceIds()).containsExactly(TRACE_ID);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void listenerFailureLogContainsOnlySafeDispatchMetadata() {
        RecordingActionListener failing = RecordingActionListener.failing(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(failing));
        Logger logger = Logger.getLogger(DefaultActionTriggerPublisher.class.getName());
        RecordingLogHandler handler = new RecordingLogHandler();
        boolean useParentHandlers = logger.getUseParentHandlers();
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
        try {
            publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    Map.of("nodeKey", "sensitive-payload-value"),
                    EventContext.empty()
            );
        } finally {
            logger.removeHandler(handler);
            logger.setUseParentHandlers(useParentHandlers);
        }

        assertThat(handler.messages()).singleElement()
                .asString()
                .contains("listener=failing-action-listener")
                .contains("actionCode=" + ACTION_CODE)
                .contains("cause=IllegalStateException")
                .doesNotContain("sensitive-payload-value")
                .doesNotContain("listener failed with secret-value");
    }

    @Test
    void cachesListenerNameBeforeDispatchFailure() {
        FirstCallOnlyNameListener failing = new FirstCallOnlyNameListener(ACTION_CODE);
        RecordingActionListener healthy = new RecordingActionListener(ACTION_CODE);
        ActionTriggerPublisher publisher = publisher(catalogWithSubmitAction(), List.of(failing, healthy));
        Logger logger = Logger.getLogger(DefaultActionTriggerPublisher.class.getName());
        RecordingLogHandler handler = new RecordingLogHandler();
        boolean useParentHandlers = logger.getUseParentHandlers();
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
        try {
            assertThat(failing.listenerNameCalls()).isEqualTo(1);

            publisher.publishSucceeded(
                    ACTION_CODE,
                    1,
                    "workflow_node",
                    "1001",
                    Map.of("nodeKey", "kyc"),
                    EventContext.empty()
            );
        } finally {
            logger.removeHandler(handler);
            logger.setUseParentHandlers(useParentHandlers);
        }

        assertThat(failing.listenerNameCalls()).isEqualTo(1);
        assertThat(healthy.received()).hasSize(1);
        assertThat(handler.messages()).singleElement()
                .asString()
                .contains("listener=first-call-listener")
                .contains("actionCode=" + ACTION_CODE);
    }

    private ActionTriggerPublisher publisher(ActionCatalog catalog, List<ActionTriggerListener> listeners) {
        return new DefaultActionTriggerPublisher(catalog, listeners, () -> "trigger-1", clock);
    }

    private static ActionCatalog catalogWithSubmitAction() {
        EventFieldDefinition nodeKey = field("nodeKey", EventFieldType.STRING, true, false);
        return catalogWithAction(Map.of(nodeKey.fieldName(), nodeKey));
    }

    private static ActionCatalog catalogWithAction(Map<String, EventFieldDefinition> fields) {
        ActionDefinition definition = new ActionDefinition(
                ACTION_CODE,
                "提交节点",
                "提交流程节点",
                "workflow",
                ActionOutcome.SUCCEEDED,
                1,
                true,
                fields
        );
        return new DefaultActionCatalog(List.of(new TestActionDefinitionProvider(
                "workflow",
                "workflow-actions",
                List.of(definition)
        )));
    }

    private static EventFieldDefinition field(
            String fieldName,
            EventFieldType fieldType,
            boolean required,
            boolean sensitive
    ) {
        return new EventFieldDefinition(
                fieldName,
                fieldType,
                required,
                !sensitive,
                !sensitive,
                sensitive,
                fieldName
        );
    }

    private static Stream<Arguments> invalidTypedPayloads() {
        return Stream.of(
                Arguments.of(EventFieldType.STRING, 1),
                Arguments.of(EventFieldType.LONG_ID, "1001"),
                Arguments.of(EventFieldType.DECIMAL, "12.50"),
                Arguments.of(EventFieldType.BOOLEAN, "true"),
                Arguments.of(EventFieldType.DATE, "2026-07-15"),
                Arguments.of(EventFieldType.DATETIME, "2026-07-15T00:00:00Z"),
                Arguments.of(EventFieldType.ENUM, 1)
        );
    }

    private static Stream<Arguments> invalidEnvelopes() {
        return Stream.of(
                invalidEnvelope("triggerId", null, ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("triggerId", " ", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("actionCode", "trigger-1", null, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("actionCode", "trigger-1", "WorkflowNodeSubmit", ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("outcome", "trigger-1", ACTION_CODE, null, 1,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("schemaVersion", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 0,
                        "workflow_node", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("bizType", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        null, "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("bizType", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        " ", "1001", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("bizId", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", null, Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("bizId", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", " ", Instant.parse("2026-07-15T00:00:00Z")),
                invalidEnvelope("occurredAt", "trigger-1", ACTION_CODE, ActionOutcome.SUCCEEDED, 1,
                        "workflow_node", "1001", null)
        );
    }

    private static Arguments invalidEnvelope(
            String fieldName,
            String triggerId,
            String actionCode,
            ActionOutcome outcome,
            int schemaVersion,
            String bizType,
            String bizId,
            Instant occurredAt
    ) {
        Supplier<ActionTriggerEnvelope> envelopeSupplier = () -> new ActionTriggerEnvelope(
                triggerId,
                actionCode,
                outcome,
                schemaVersion,
                bizType,
                bizId,
                occurredAt,
                Map.of(),
                Map.of()
        );
        return Arguments.of(fieldName, envelopeSupplier);
    }

    private static Stream<Arguments> invalidBusinessReferences() {
        return Stream.of(
                Arguments.of("bizType", null, "1001"),
                Arguments.of("bizType", " ", "1001"),
                Arguments.of("bizId", "workflow_node", null),
                Arguments.of("bizId", "workflow_node", " ")
        );
    }

    private static Stream<Arguments> invalidListeners() {
        return Stream.of(
                Arguments.of("listenerName", listener(null, ACTION_CODE)),
                Arguments.of("listenerName", listener(" ", ACTION_CODE)),
                Arguments.of("actionCode", listener("invalid-action-code", null)),
                Arguments.of("actionCode", listener("invalid-action-code", " ")),
                Arguments.of("actionCode", listener("invalid-action-code", "WorkflowNodeSubmit"))
        );
    }

    private static ActionTriggerListener listener(String listenerName, String actionCode) {
        return new ActionTriggerListener() {
            @Override
            public String listenerName() {
                return listenerName;
            }

            @Override
            public String actionCode() {
                return actionCode;
            }

            @Override
            public void onAction(ActionTriggerEnvelope envelope) {
            }
        };
    }

    private static ActionTriggerListener orderedListener(
            String listenerName,
            String actionCode,
            List<String> dispatchOrder
    ) {
        return new ActionTriggerListener() {
            @Override
            public String listenerName() {
                return listenerName;
            }

            @Override
            public String actionCode() {
                return actionCode;
            }

            @Override
            public void onAction(ActionTriggerEnvelope envelope) {
                dispatchOrder.add(listenerName);
            }
        };
    }

    private record TestActionDefinitionProvider(
            String sourceModule,
            String providerId,
            List<ActionDefinition> definitions
    ) implements ActionDefinitionProvider {
    }

    private static class RecordingActionListener implements ActionTriggerListener {
        private final String actionCode;
        private final boolean fail;
        private final List<ActionTriggerEnvelope> received = new ArrayList<>();
        private final List<String> receivedTraceIds = new ArrayList<>();

        private RecordingActionListener(String actionCode) {
            this(actionCode, false);
        }

        private RecordingActionListener(String actionCode, boolean fail) {
            this.actionCode = actionCode;
            this.fail = fail;
        }

        private static RecordingActionListener failing(String actionCode) {
            return new RecordingActionListener(actionCode, true);
        }

        @Override
        public String listenerName() {
            return fail ? "failing-action-listener" : "recording-action-listener";
        }

        @Override
        public String actionCode() {
            return actionCode;
        }

        @Override
        public void onAction(ActionTriggerEnvelope envelope) {
            if (fail) {
                throw new IllegalStateException("listener failed with secret-value");
            }
            received.add(envelope);
            receivedTraceIds.add(TraceContext.currentTraceId());
        }

        List<ActionTriggerEnvelope> received() {
            return received;
        }

        private List<String> receivedTraceIds() {
            return receivedTraceIds;
        }
    }

    private static final class CountingActionListener extends RecordingActionListener {
        private int actionCodeCalls;

        private CountingActionListener(String actionCode) {
            super(actionCode);
        }

        @Override
        public String actionCode() {
            actionCodeCalls++;
            return super.actionCode();
        }

        private int actionCodeCalls() {
            return actionCodeCalls;
        }
    }

    private static final class RecordingEventMetrics implements EventMetrics {
        private final List<String> listenerOutcomes = new ArrayList<>();

        @Override
        public void recordPublished(String eventType, EventDispatchMode dispatchMode) {
        }

        @Override
        public void recordListener(
                String eventType,
                String listenerName,
                EventDispatchMode dispatchMode,
                String outcome,
                Duration duration
        ) {
            listenerOutcomes.add(eventType + ":" + listenerName + ":" + dispatchMode + ":" + outcome);
        }
    }

    private static final class FirstCallOnlyNameListener implements ActionTriggerListener {
        private final String actionCode;
        private int listenerNameCalls;

        private FirstCallOnlyNameListener(String actionCode) {
            this.actionCode = actionCode;
        }

        @Override
        public String listenerName() {
            listenerNameCalls++;
            if (listenerNameCalls > 1) {
                throw new IllegalStateException("listenerName must not be called again");
            }
            return "first-call-listener";
        }

        @Override
        public String actionCode() {
            return actionCode;
        }

        @Override
        public void onAction(ActionTriggerEnvelope envelope) {
            throw new IllegalStateException("listener failed");
        }

        private int listenerNameCalls() {
            return listenerNameCalls;
        }
    }

    private static final class RecordingLogHandler extends Handler {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                messages.add(record.getMessage());
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        private List<String> messages() {
            return messages;
        }
    }
}
