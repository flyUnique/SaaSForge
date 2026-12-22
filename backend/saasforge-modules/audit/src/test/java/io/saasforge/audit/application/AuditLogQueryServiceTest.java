package io.saasforge.audit.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditLogSearchCriteria;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditLogQueryServiceTest {

    @Test
    void restrictsQueriesToTheCurrentAppAndTenant() {
        InMemoryAuditLogRepository repository = new InMemoryAuditLogRepository(List.of(
                record(1L, 2L, "event-current"),
                record(1L, 3L, "event-other-tenant"),
                record(9L, 2L, "event-other-app")
        ));
        AuditLogQueryService service = new AuditLogQueryService(repository, new tools.jackson.databind.json.JsonMapper());

        AuditLogPage page = service.list(query(securityContext(1L, 2L), 1, 20));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(AuditLogView::eventId).containsExactly("event-current");
        assertThat(page.items()).extracting(AuditLogView::payload).containsExactly("{\"fileRef\":\"file-001\"}");
        assertThat(repository.criteria()).isEqualTo(new AuditLogSearchCriteria(io.saasforge.security.ExecutionScope.APP,
                1L,
                2L,
                "file.asset.downloaded",
                "file.asset",
                "asset-001",
                "trace-001",
                null,
                null));
    }

    @Test
    void rejectsPageNumbersBelowOne() {
        assertThatThrownBy(() -> new AuditLogQuery(
                securityContext(1L, 2L),
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                20
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pageNo must be greater than or equal to 1");
    }

    @Test
    void rejectsPageSizesOutsideTheSupportedRange() {
        assertThatThrownBy(() -> new AuditLogQuery(
                securityContext(1L, 2L),
                null,
                null,
                null,
                null,
                null,
                null,
                1,
                101
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pageSize must be between 1 and 100");
    }

    @Test
    void acceptsTheLargestSupportedOffset() {
        AuditLogQuery query = query(
                securityContext(1L, 2L),
                Integer.MAX_VALUE / 100 + 1,
                100
        );

        assertThat(query.offset()).isEqualTo(Integer.MAX_VALUE / 100 * 100);
    }

    @Test
    void rejectsOffsetsThatExceedTheIntegerRange() {
        assertThatThrownBy(() -> query(securityContext(1L, 2L), 1_431_655_767, 3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("offset must not exceed Integer.MAX_VALUE");
    }

    private static AuditLogQuery query(SecurityContext context, int pageNo, int pageSize) {
        return new AuditLogQuery(
                context,
                "file.asset.downloaded",
                "file.asset",
                "asset-001",
                "trace-001",
                null,
                null,
                pageNo,
                pageSize
        );
    }

    private static SecurityContext securityContext(Long appId, Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "TCSP", "Tenant " + tenantId, 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Ada", "INTERNAL"),
                java.util.Set.of("SYS_USER"),
                java.util.Set.of(),
                List.of(),
                "trace-001"
        );
    }

    private static AuditLogRecord record(Long appId, Long tenantId, String eventId) {
        return new AuditLogRecord(io.saasforge.security.ExecutionScope.APP,
                appId,
                tenantId,
                eventId,
                "audit.recorded",
                1,
                "SYS_USER",
                1001L,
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
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                AuditPayloadPersistencePolicy.MASKED,
                AuditRetentionClass.SECURITY,
                Instant.parse("2028-07-19T08:00:00Z"),
                null,
                Map.of("fileRef", "file-001"),
                Instant.parse("2026-07-20T08:00:01Z"));
    }

    private static final class InMemoryAuditLogRepository implements AuditLogRepository {

        private final List<AuditLogRecord> records;
        private AuditLogSearchCriteria criteria;

        private InMemoryAuditLogRepository(List<AuditLogRecord> records) {
            this.records = new ArrayList<>(records);
        }

        @Override
        public void append(AuditLogRecord record) {
            records.add(record);
        }

        @Override
        public List<AuditLogRecord> findPage(AuditLogSearchCriteria criteria, int offset, int limit) {
            this.criteria = criteria;
            return matching(criteria).stream().skip(offset).limit(limit).toList();
        }

        @Override
        public long count(AuditLogSearchCriteria criteria) {
            this.criteria = criteria;
            return matching(criteria).size();
        }

        private List<AuditLogRecord> matching(AuditLogSearchCriteria criteria) {
            return records.stream()
                    .filter(record -> record.sourceAppId().equals(criteria.sourceAppId()))
                    .filter(record -> record.tenantId().equals(criteria.tenantId()))
                    .filter(record -> criteria.action() == null || criteria.action().equals(record.action()))
                    .filter(record -> criteria.resourceType() == null || criteria.resourceType().equals(record.resourceType()))
                    .filter(record -> criteria.resourceId() == null || criteria.resourceId().equals(record.resourceId()))
                    .filter(record -> criteria.traceId() == null || criteria.traceId().equals(record.traceId()))
                    .filter(record -> criteria.occurredFrom() == null || !record.occurredAt().isBefore(criteria.occurredFrom()))
                    .filter(record -> criteria.occurredTo() == null || !record.occurredAt().isAfter(criteria.occurredTo()))
                    .toList();
        }

        private AuditLogSearchCriteria criteria() {
            return criteria;
        }
    }
}
