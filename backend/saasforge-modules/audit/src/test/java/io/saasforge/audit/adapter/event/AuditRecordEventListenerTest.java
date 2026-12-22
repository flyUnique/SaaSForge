package io.saasforge.audit.adapter.event;

import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.AsyncEventDispatcher;
import io.saasforge.event.port.EventDispatchFailureHandler;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.event.publisher.DefaultEventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuditRecordEventListenerTest {

    @Test
    void defaultsSecurityRetentionDeadlineToTwoYears() {
        EventEnvelope envelope = envelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.PUBLIC,
                Map.of("fileRef", "file-001")
        );
        Map<String, Object> payload = new LinkedHashMap<>(envelope.payload());
        payload.put("retentionClass", AuditRetentionClass.SECURITY.name());
        EventEnvelope classifiedEnvelope = new EventEnvelope(
                envelope.eventId(),
                envelope.eventType(),
                envelope.schemaVersion(),
                envelope.aggregateType(),
                envelope.aggregateId(),
                envelope.occurredAt(),
                payload,
                envelope.context()
        );

        AuditLogRecord record = new AuditRecordEventMapper().toRecord(classifiedEnvelope);

        assertThat(record.retentionClass()).isEqualTo(AuditRetentionClass.SECURITY);
        assertThat(record.retentionUntil()).isEqualTo(
                Instant.parse("2026-07-20T08:00:00Z").plusSeconds(730L * 24 * 60 * 60)
        );
    }

    @Test
    void appendsTheMappedAuditRecord() {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditRecordEventListener listener = new AuditRecordEventListener(repository, new AuditRecordEventMapper(), transactionManager());
        EventEnvelope envelope = new EventEnvelope(
                "event-001",
                "audit.recorded",
                2,
                "file.asset",
                "asset-001",
                Instant.parse("2026-07-20T08:00:00Z"),
                new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                "SYS_USER",
                3L,
                "Ada",
                "file.asset.downloaded",
                "file.asset",
                "asset-001",
                "ASSET-001",
                AuditOutcome.SUCCESS,
                null,
                Instant.parse("2026-07-20T08:00:00Z"),
                "trace-001",
                "127.0.0.1",
                "JUnit",
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                AuditPayloadPersistencePolicy.MASKED,
                AuditRetentionClass.SECURITY,
                null,
                Map.of("fileRef", "file-001")).payload(),
                auditEvent().eventContext().values()
        );

        listener.onEvent(envelope);

        ArgumentCaptor<AuditLogRecord> captor = ArgumentCaptor.forClass(AuditLogRecord.class);
        verify(repository).append(captor.capture());
        assertThat(captor.getValue().action()).isEqualTo("file.asset.downloaded");
        assertThat(captor.getValue().payloadPersistencePolicy())
                .isEqualTo(AuditPayloadPersistencePolicy.MASKED);
    }

    @Test
    void rejectsSecretReferencePayloadContainingRawOcrContent() {
        EventEnvelope envelope = envelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("ocrRawContent", "passport scan text")
        );

        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited audit payload field");
    }

    @Test
    void allowsRequiredFileAuditReferenceMetadataButRejectsGenericActions() {
        AuditLogRecord record = new AuditRecordEventMapper().toRecord(fileEnvelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of(
                        "fileCode", "FILE-001",
                        "bizType", "document_case",
                        "bizId", "DOC-001",
                        "sourceAction", "internal_processing:data-exchange:IMPORT_SOURCE"
                )
        ));

        assertThat(record.payload()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "fileCode", "FILE-001",
                "bizType", "document_case",
                "bizId", "DOC-001",
                "sourceAction", "internal_processing:data-exchange:IMPORT_SOURCE"
        ));
        assertThat(new AuditRecordEventMapper().toRecord(fileEnvelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of(
                        "fileCode", "FILE-001",
                        "bizType", "SANDBOX_WORKSPACE_ARTIFACT",
                        "bizId", "2095687522519658498",
                        "sourceAction", "internal_artifact_direct_created"
                )
        )).payload()).containsEntry("bizType", "SANDBOX_WORKSPACE_ARTIFACT");
        for (String sourceAction : List.of(
                "internal_processing:ai",
                "internal_processing:ocr",
                "internal_processing:document_template_source",
                "internal_processing:data-exchange:IMPORT_SOURCE",
                "internal_processing:sandbox-input:REAL_RUNTIME_SMOKE_INPUT",
                "internal_artifact_grant_created",
                "internal_artifact_finalized",
                "internal_artifact_direct_created",
                "internal_delete:data_retention_cleanup",
                "discard_upload"
        )) {
            assertThat(new AuditRecordEventMapper().toRecord(fileEnvelope(
                    AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                    AuditPayloadSensitivity.SECRET_REF,
                    Map.of("fileCode", "FILE-001", "sourceAction", sourceAction)
            )).payload()).containsEntry("sourceAction", sourceAction);
        }
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(
                "customer.profile.updated",
                "customer_profile",
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("bizType", "document_case")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("File audit SECRET_REF payload field is not allowed");
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(
                "customer.profile.updated",
                "file_asset",
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("bizType", "document_case")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("File audit SECRET_REF payload field is not allowed");
        for (String sourceAction : List.of(
                "Ada Lovelace",
                "alice",
                "internal_processing:alice",
                "internal_processing:document_template_source_unregistered",
                "internal_delete:alice",
                "internal_delete:data_exchange_retention_cleanup"
        )) {
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(fileEnvelope(
                    AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                    AuditPayloadSensitivity.SECRET_REF,
                    Map.of("fileCode", "FILE-001", "sourceAction", sourceAction)
            )))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("sourceAction must be a known file action");
        }
        assertThat(new AuditRecordEventMapper().toRecord(fileEnvelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("fileCode", "FILE-001", "sourceAction", "upload_direct")
        )).payload()).containsEntry("sourceAction", "upload_direct");
        for (String sourceAction : List.of(
                "attach_processing_binding",
                "internal_processing:file-parse-archive-input",
                "internal_processing:file-parse-input",
                "internal_processing:file-parse-input-validate",
                "internal_processing:file-parse-preprocess-v2",
                "internal_processing:file-parse-artifact-preview",
                "internal_processing:file-parse-ocr-extract",
                "internal_processing:file-parse-stage-input-validate",
                "internal_processing:file-parse-stage-preprocess",
                "internal_processing:file-parse-stage-extract",
                "internal_processing:file-parse-stage-normalize",
                "internal_processing:file-parse-stage-business-match",
                "internal_processing:file-parse-stage-business-validate",
                "internal_processing:file-parse-stage-build-candidate",
                "internal_processing:file-parse-stage-restore",
                "internal_processing:file-parse-workspace-artifact-extract"
        )) {
            assertThat(new AuditRecordEventMapper().toRecord(fileEnvelope(
                    AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                    AuditPayloadSensitivity.SECRET_REF,
                    Map.of("fileCode", "FILE-001", "sourceAction", sourceAction)
            )).payload()).containsEntry("sourceAction", sourceAction);
        }
    }

    @Test
    void mapsSharedFileOwnerSeparatelyFromCallerAndActor() {
        AuditLogRecord record = new AuditRecordEventMapper().toRecord(fileEnvelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("fileCode", "FILE-001", "sourceAction", "internal_processing:document_template_source",
                        "fileOwnerTenantId", "9007199254740999")
        ));

        assertThat(record.sourceAppId()).isEqualTo(1L);
        assertThat(record.tenantId()).isEqualTo(2L);
        assertThat(record.actorType()).isEqualTo("SYS_USER");
        assertThat(record.actorId()).isEqualTo(3L);
        assertThat(record.payload()).containsEntry("fileOwnerTenantId", "9007199254740999");
    }

    @Test
    void rejectsMaskedPayloadContainingBankAccountData() {
        EventEnvelope envelope = envelope(
                AuditPayloadPersistencePolicy.MASKED,
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                Map.of("bankAccountNumber", "123456789")
        );

        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited audit payload field");
    }

    @Test
    void mapsNonePolicyWithoutNestedPayloadAsAnEmptyObject() {
        EventEnvelope envelope = envelope(
                AuditPayloadPersistencePolicy.NONE,
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                null
        );

        AuditLogRecord record = new AuditRecordEventMapper().toRecord(envelope);

        assertThat(record.payload()).isEmpty();
    }

    @Test
    void rejectsPersonalAndFreeTextSummaryFields() {
        for (String fieldName : List.of("email", "phone", "comment", "message")) {
            EventEnvelope envelope = envelope(
                    AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                    AuditPayloadSensitivity.PUBLIC,
                    Map.of(fieldName, "plain text")
            );

            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsProhibitedPlaintextHiddenBehindReferenceFields() {
        List<EventEnvelope> prohibitedEnvelopes = List.of(
                envelope(
                        AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                        AuditPayloadSensitivity.PUBLIC,
                        Map.of("bankRef", "1234567890123456")
                ),
                envelope(
                        AuditPayloadPersistencePolicy.MASKED,
                        AuditPayloadSensitivity.SENSITIVE_MASKED,
                        Map.of("identityRef", "11010519491231002X")
                ),
                envelope(
                        AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                        AuditPayloadSensitivity.SECRET_REF,
                        Map.of("fileRef", "https://storage.example.com/passport.pdf")
                )
        );

        for (EventEnvelope envelope : prohibitedEnvelopes) {
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("prohibited audit payload field");
        }

        AuditLogRecord record = new AuditRecordEventMapper().toRecord(envelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.PUBLIC,
                Map.of(
                        "fileRef", "file-001",
                        "documentRef", "secret://document/123",
                        "documentHash", "sha256:abc"
                )
        ));

        assertThat(record.payload())
                .containsEntry("fileRef", "file-001")
                .containsEntry("documentRef", "secret://document/123")
                .containsEntry("documentHash", "sha256:abc");
    }

    @Test
    void rejectsUnmaskedValuesForMaskedFieldsAndAcceptsVisibleMasks() {
        EventEnvelope rawEnvelope = envelope(
                AuditPayloadPersistencePolicy.MASKED,
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                Map.of("maskedBankAccount", "1234567890")
        );
        EventEnvelope maskedEnvelope = envelope(
                AuditPayloadPersistencePolicy.MASKED,
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                Map.of("maskedBankAccount", "****7890")
        );

        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(rawEnvelope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mask marker");
        assertThat(new AuditRecordEventMapper().toRecord(maskedEnvelope).payload())
                .containsEntry("maskedBankAccount", "****7890");
    }

    @Test
    void rejectsForbiddenFullInternalPayloadFields() {
        for (String fieldName : List.of("bankAccountNumber", "ocrRawText", "aiInput")) {
            EventEnvelope envelope = envelope(
                    AuditPayloadPersistencePolicy.FULL_INTERNAL,
                    AuditPayloadSensitivity.INTERNAL,
                    Map.of(fieldName, "restricted plain text")
            );

            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("no explicit payload contract");
        }
    }

    @Test
    void rejectsNonEmptyFullInternalPayloadWithoutAnActionContract() {
        for (String value : List.of("person@example.com", "+85212345678", "internal-detail-001")) {
            EventEnvelope envelope = envelope(
                    AuditPayloadPersistencePolicy.FULL_INTERNAL,
                    AuditPayloadSensitivity.INTERNAL,
                    Map.of("details", value)
            );

            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("no explicit payload contract");
        }
    }

    @Test
    void limitsSecretReferenceSensitivityToReferenceFields() {
        EventEnvelope allowedEnvelope = envelope(
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("documentRef", "secret://document/123", "documentHash", "sha256:abc")
        );
        EventEnvelope maskedSnapshotEnvelope = envelope(
                AuditPayloadPersistencePolicy.MASKED,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("maskedEmail", "***@example.com")
        );

        assertThat(new AuditRecordEventMapper().toRecord(allowedEnvelope).payload())
                .containsEntry("documentRef", "secret://document/123");
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(maskedSnapshotEnvelope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SECRET_REF");
    }

    @Test
    void rejectsSecretReferenceSensitivityWithMaskedPersistence() {
        EventEnvelope maskedEnvelope = envelope(
                AuditPayloadPersistencePolicy.MASKED,
                AuditPayloadSensitivity.SECRET_REF,
                Map.of("maskedEmail", "***@example.com")
        );

        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(maskedEnvelope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("only supports NONE and SUMMARY_ONLY");
    }

    @Test
    void usesAfterCommitDispatchAndDelegatesListenerFailuresToTheEventRuntime() {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("database unavailable"))
                .when(repository)
                .append(org.mockito.ArgumentMatchers.any(AuditLogRecord.class));
        AuditRecordEventListener listener = new AuditRecordEventListener(repository, new AuditRecordEventMapper(), transactionManager());
        AtomicReference<EventDispatchMode> reportedMode = new AtomicReference<>();
        EventDispatchFailureHandler failureHandler = (listenerName, dispatchMode, envelope, exception) ->
                reportedMode.set(dispatchMode);
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(listener),
                unavailableAsyncDispatcher(),
                unavailableOutboxPublisher(),
                () -> "event-001",
                Clock.systemUTC(),
                failureHandler
        );

        publisher.publishAfterCommit(auditEvent(), auditEvent().eventContext());

        assertThat(listener.dispatchMode()).isEqualTo(EventDispatchMode.SYNC_AFTER_COMMIT);
        assertThat(reportedMode).hasValue(EventDispatchMode.SYNC_AFTER_COMMIT);
    }

    @Test
    void persistsThePublicationTimePayloadAfterCommit() {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditRecordEventListener listener = new AuditRecordEventListener(repository, new AuditRecordEventMapper(), transactionManager());
        AtomicReference<Exception> dispatchFailure = new AtomicReference<>();
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(listener),
                unavailableAsyncDispatcher(),
                unavailableOutboxPublisher(),
                () -> "event-001",
                Clock.systemUTC(),
                (listenerName, dispatchMode, envelope, exception) -> dispatchFailure.set(exception)
        );
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fileRef", "file-001");
        List<String> references = new java.util.ArrayList<>(List.of("ref-001"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", summary);
        payload.put("references", references);
        AuditRecordEvent event = auditEvent(payload);

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish(event, event.eventContext());
            summary.put("email", "person@example.com");
            references.add("ref-unsafe");
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(dispatchFailure.get()).isNull();
        ArgumentCaptor<AuditLogRecord> captor = ArgumentCaptor.forClass(AuditLogRecord.class);
        verify(repository).append(captor.capture());
        assertThat(captor.getValue().payload())
                .containsEntry("references", List.of("ref-001"));
        @SuppressWarnings("unchecked")
        Map<String, Object> persistedSummary = (Map<String, Object>) captor.getValue().payload().get("summary");
        assertThat(persistedSummary).containsEntry("fileRef", "file-001").doesNotContainKey("email");
    }

    private static AuditRecordEvent auditEvent() {
        return auditEvent(Map.of("fileRef", "file-001"));
    }

    private static AuditRecordEvent auditEvent(Map<String, Object> payload) {
        return new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                "SYS_USER",
                3L,
                null,
                "file.asset.downloaded",
                "file.asset",
                "asset-001",
                null,
                AuditOutcome.SUCCESS,
                null,
                Instant.parse("2026-07-20T08:00:00Z"),
                null,
                null,
                null,
                AuditPayloadSensitivity.PUBLIC,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditRetentionClass.SECURITY,
                null,
                payload);
    }

    private static org.springframework.transaction.PlatformTransactionManager transactionManager() {
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        org.mockito.Mockito.when(manager.getTransaction(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> new org.springframework.transaction.support.SimpleTransactionStatus());
        return manager;
    }

    private static AsyncEventDispatcher unavailableAsyncDispatcher() {
        return (listenerName, envelope) -> {
            throw new UnsupportedOperationException("not used by SYNC_AFTER_COMMIT");
        };
    }

    private static OutboxEventPublisher unavailableOutboxPublisher() {
        return (listenerName, envelope) -> {
            throw new UnsupportedOperationException("not used by SYNC_AFTER_COMMIT");
        };
    }

    private static EventEnvelope envelope(
            AuditPayloadPersistencePolicy policy,
            AuditPayloadSensitivity sensitivity,
            Map<String, Object> nestedPayload
    ) {
        return envelope("file.asset.downloaded", "file.asset", policy, sensitivity, nestedPayload);
    }

    private static EventEnvelope fileEnvelope(
            AuditPayloadPersistencePolicy policy,
            AuditPayloadSensitivity sensitivity,
            Map<String, Object> nestedPayload
    ) {
        return envelope("file.asset.downloaded", "file_asset", policy, sensitivity, nestedPayload);
    }

    private static EventEnvelope envelope(
            String action,
            String resourceType,
            AuditPayloadPersistencePolicy policy,
            AuditPayloadSensitivity sensitivity,
            Map<String, Object> nestedPayload
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("executionScope", "APP");
        payload.put("sourceAppId", 1L);
        payload.put("tenantId", 2L);
        payload.put("actorType", "SYS_USER");
        payload.put("actorId", 3L);
        payload.put("action", action);
        payload.put("resourceType", resourceType);
        payload.put("outcome", AuditOutcome.SUCCESS.name());
        payload.put("occurredAt", "2026-07-20T08:00:00Z");
        payload.put("payloadSensitivity", sensitivity.name());
        payload.put("payloadPersistencePolicy", policy.name());
        payload.put("retentionClass", AuditRetentionClass.SECURITY.name());
        if (nestedPayload != null) {
            payload.put("payload", nestedPayload);
        }
        return new EventEnvelope(
                "event-001",
                AuditRecordEvent.EVENT_TYPE,
                2,
                resourceType,
                "asset-001",
                Instant.parse("2026-07-20T08:00:00Z"),
                payload,
                auditEvent().eventContext().values()
        );
    }
}
