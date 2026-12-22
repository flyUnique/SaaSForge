package io.saasforge.audit.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditLogSearchCriteria;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRetentionClass;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusAuditLogRepositoryTest {

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "audit-log-repository-test"),
                AuditLogEntity.class
        );
    }

    @Test
    void appendsGeneratedIdAndSerializedPayload() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        repository.append(record("event-001"));

        org.mockito.ArgumentCaptor<AuditLogEntity> captor = org.mockito.ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(mapper).insertIgnoreDuplicateEvent(captor.capture());
        assertThat(captor.getValue().getId()).isNotNull();
        assertThat(captor.getValue().getPayload()).isEqualTo("{\"fileRef\":\"file-001\"}");
    }

    @Test
    void usesConflictIgnoringInsertForAnIdempotentReplay() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        when(mapper.insertIgnoreDuplicateEvent(any(AuditLogEntity.class))).thenReturn(0);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        repository.append(record("event-001"));

        verify(mapper).insertIgnoreDuplicateEvent(any(AuditLogEntity.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countUsesFilteringCriteriaWithoutListOrdering() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        when(mapper.selectCount(any())).thenReturn(2L);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        long total = repository.count(criteria());

        assertThat(total).isEqualTo(2L);
        ArgumentCaptor<Wrapper<AuditLogEntity>> wrapper = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectCount(wrapper.capture());
        String sqlSegment = wrapper.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("source_app_id", "tenant_id");
        assertThat(sqlSegment).doesNotContainIgnoringCase("ORDER BY");
    }

    @Test
    void rejectsUnsafeDirectRecordConstructionBeforeTheMapperIsInvoked() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThatThrownBy(() -> repository.append(record(
                "event-unsafe",
                AuditPayloadPersistencePolicy.MASKED,
                Map.of("email", "person@example.com")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited audit payload field");
        verifyNoInteractions(mapper);
    }

    @Test
    void rejectsDirectFullInternalRecordWithoutAnActionContractBeforeTheMapperIsInvoked() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThatThrownBy(() -> repository.append(record(
                "event-full-internal",
                AuditPayloadPersistencePolicy.FULL_INTERNAL,
                AuditPayloadSensitivity.INTERNAL,
                Map.of("details", "person@example.com")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no explicit payload contract");
        verifyNoInteractions(mapper);
    }

    @Test
    void validatesSchemaVersionAndRequiredStringsAgainstTheDatabaseContract() {
        assertThatThrownBy(() -> new AuditLogRecord(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                "event-001",
                "audit.recorded",
                0,
                "SYS_USER",
                3L,
                null,
                null,
                "file.asset.downloaded",
                "file.asset",
                null,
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
                Instant.parse("2028-07-19T08:00:00Z"),
                null,
                Map.of("fileRef", "file-001"),
                Instant.parse("2026-07-20T08:00:01Z")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("schemaVersion");
        assertThatThrownBy(() -> record("event-001", AuditPayloadPersistencePolicy.SUMMARY_ONLY, Map.of("unexpectedField", "x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void deepCopiesAndFreezesValidatedNestedSummaryPayloads() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        MybatisPlusAuditLogRepository repository = new MybatisPlusAuditLogRepository(mapper, new tools.jackson.databind.json.JsonMapper());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fileRef", "file-001");
        Map<String, Object> summaries = new LinkedHashMap<>();
        summaries.put("documentRef", "document-001");
        List<String> references = new ArrayList<>(List.of("ref-001"));
        Set<String> documentRefs = new LinkedHashSet<>(List.of("ref-set-001"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", summary);
        payload.put("summaries", summaries);
        payload.put("references", references);
        payload.put("documentRefs", documentRefs);
        AuditLogRecord record = record(
                "event-nested",
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditPayloadSensitivity.PUBLIC,
                payload
        );

        summary.put("email", "person@example.com");
        summaries.put("comment", "unsafe text");
        references.add("ref-unsafe");
        documentRefs.add("ref-set-unsafe");

        assertThat(record.payload()).containsEntry("references", List.of("ref-001"));
        assertThat(record.payload()).containsEntry("documentRefs", List.of("ref-set-001"));
        assertThat(record.payload()).doesNotContainKey("email");
        assertThatThrownBy(() -> record.payload().put("email", "person@example.com"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> frozenSummary = (Map<String, Object>) record.payload().get("summary");
        assertThatThrownBy(() -> frozenSummary.put("email", "person@example.com"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> frozenSummaries = (Map<String, Object>) record.payload().get("summaries");
        assertThatThrownBy(() -> frozenSummaries.put("comment", "unsafe text"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        List<String> frozenReferences = (List<String>) record.payload().get("references");
        assertThatThrownBy(() -> frozenReferences.add("ref-unsafe"))
                .isInstanceOf(UnsupportedOperationException.class);
        @SuppressWarnings("unchecked")
        List<String> frozenDocumentRefs = (List<String>) record.payload().get("documentRefs");
        assertThatThrownBy(() -> frozenDocumentRefs.add("ref-set-unsafe"))
                .isInstanceOf(UnsupportedOperationException.class);

        repository.append(record);

        org.mockito.ArgumentCaptor<AuditLogEntity> captor = org.mockito.ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(mapper).insertIgnoreDuplicateEvent(captor.capture());
        assertThat(captor.getValue().getPayload())
                .contains("file-001")
                .contains("document-001")
                .contains("ref-001")
                .contains("ref-set-001")
                .doesNotContain("person@example.com")
                .doesNotContain("unsafe text")
                .doesNotContain("ref-unsafe")
                .doesNotContain("ref-set-unsafe");
    }

    private static AuditLogRecord record(String eventId) {
        return record(eventId, AuditPayloadPersistencePolicy.MASKED, Map.of("fileRef", "file-001"));
    }

    private static AuditLogSearchCriteria criteria() {
        return new AuditLogSearchCriteria(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private static AuditLogRecord record(
            String eventId,
            AuditPayloadPersistencePolicy policy,
            Map<String, Object> payload
    ) {
        return record(
                eventId,
                policy,
                policy == AuditPayloadPersistencePolicy.FULL_INTERNAL
                        ? AuditPayloadSensitivity.INTERNAL
                        : AuditPayloadSensitivity.SENSITIVE_MASKED,
                payload
        );
    }

    private static AuditLogRecord record(
            String eventId,
            AuditPayloadPersistencePolicy policy,
            AuditPayloadSensitivity sensitivity,
            Map<String, Object> payload
    ) {
        return new AuditLogRecord(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                eventId,
                "audit.recorded",
                1,
                "SYS_USER",
                3L,
                "Ada",
                null,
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
                sensitivity,
                policy,
                AuditRetentionClass.SECURITY,
                Instant.parse("2028-07-19T08:00:00Z"),
                null,
                payload,
                Instant.parse("2026-07-20T08:00:01Z"));
    }
}
