package io.saasforge.audit.event;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditRecordEventTest {

    private static final Instant NOW = Instant.parse("2026-07-20T10:15:30Z");

    @Test
    void carriesRetentionMetadataOutsideTheNestedAuditPayload() {
        AuditRecordEvent event = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                10L,
                "SYS_USER",
                9001L,
                null,
                "file.asset.downloaded",
                "file_asset",
                "FILE-001",
                null,
                AuditOutcome.SUCCESS,
                null,
                NOW,
                null,
                null,
                null,
                AuditPayloadSensitivity.SECRET_REF,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditRetentionClass.SECURITY,
                null,
                Map.of("fileCode", "FILE-001"));

        assertThat(event.payload())
                .containsEntry("retentionClass", "SECURITY")
                .doesNotContainKey("retentionUntil");
        @SuppressWarnings("unchecked")
        Map<String, Object> nestedPayload = (Map<String, Object>) event.payload().get("payload");
        assertThat(nestedPayload)
                .doesNotContainKey("retentionClass")
                .doesNotContainKey("retentionUntil");
    }

    @Test
    void exposesStableDomainEventContract() {
        AuditRecordEvent event = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                10L,
                "SYS_USER",
                9001L,
                "Ops User",
                "file.asset.downloaded",
                "file_asset",
                "FILE-001",
                "passport-copy",
                AuditOutcome.SUCCESS,
                null,
                NOW,
                "trace-1",
                "127.0.0.1",
                "JUnit",
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                AuditPayloadPersistencePolicy.MASKED,
                AuditRetentionClass.SECURITY,
                null,
                Map.of("fileCode", "FILE-001", "filenameMask", "p***.pdf"));

        assertThat(event.eventType()).isEqualTo("audit.recorded");
        assertThat(event.schemaVersion()).isEqualTo(2);
        assertThat(event.aggregateType()).isEqualTo("file_asset");
        assertThat(event.aggregateId()).isEqualTo("FILE-001");
        assertThat(event.payload())
                .doesNotContainKey("appId")
                .containsEntry("sourceAppId", 1L)
                .containsEntry("tenantId", 10L)
                .containsEntry("action", "file.asset.downloaded")
                .containsEntry("payloadSensitivity", "SENSITIVE_MASKED")
                .containsEntry("payloadPersistencePolicy", "MASKED");
    }

    @Test
    void rejectsFullInternalPersistenceForSensitivePayloads() {
        assertThatThrownBy(() -> new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                10L,
                "SYS_USER",
                9001L,
                "Ops User",
                "ocr.recognition.read_sensitive",
                "ocr_recognition",
                "100",
                null,
                AuditOutcome.SUCCESS,
                null,
                NOW,
                "trace-1",
                null,
                null,
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                AuditPayloadPersistencePolicy.FULL_INTERNAL,
                AuditRetentionClass.SECURITY,
                null,
                Map.of("plainText", "not allowed")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FULL_INTERNAL");
    }

    @Test
    void snapshotsAndFreezesNestedAuditPayloadValues() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fileRef", "file-001");
        List<String> references = new ArrayList<>(List.of("ref-001"));
        Set<String> documentRefs = new LinkedHashSet<>(List.of("document-001"));
        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("summary", summary);
        auditPayload.put("references", references);
        auditPayload.put("documentRefs", documentRefs);
        AuditRecordEvent event = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                1L,
                10L,
                "SYS_USER",
                9001L,
                null,
                "file.asset.downloaded",
                "file_asset",
                "FILE-001",
                null,
                AuditOutcome.SUCCESS,
                null,
                NOW,
                null,
                null,
                null,
                AuditPayloadSensitivity.PUBLIC,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditRetentionClass.SECURITY,
                null,
                auditPayload);

        summary.put("email", "person@example.com");
        references.add("ref-unsafe");
        documentRefs.add("document-unsafe");

        @SuppressWarnings("unchecked")
        Map<String, Object> eventPayload = (Map<String, Object>) event.payload().get("payload");
        assertThat(eventPayload).containsEntry("references", List.of("ref-001"));
        assertThat(eventPayload).containsEntry("documentRefs", List.of("document-001"));
        @SuppressWarnings("unchecked")
        Map<String, Object> frozenSummary = (Map<String, Object>) eventPayload.get("summary");
        assertThat(frozenSummary).doesNotContainKey("email");
        assertThatThrownBy(() -> eventPayload.put("email", "person@example.com"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> frozenSummary.put("email", "person@example.com"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        List<String> frozenReferences = (List<String>) eventPayload.get("references");
        assertThatThrownBy(() -> frozenReferences.add("ref-unsafe"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        List<String> frozenDocumentRefs = (List<String>) eventPayload.get("documentRefs");
        assertThatThrownBy(() -> frozenDocumentRefs.add("document-unsafe"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
