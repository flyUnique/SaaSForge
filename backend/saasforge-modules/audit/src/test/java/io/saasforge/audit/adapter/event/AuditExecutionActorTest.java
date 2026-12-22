package io.saasforge.audit.adapter.event;

import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.event.model.EventEnvelope;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditExecutionActorTest {
    @Test void acceptsOnlyScopedSystemExecutionWithoutARegisteredIdentity() {
        for (long app : new long[]{2L, 83L}) {
            var event = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                app,
                3L,
                "SYSTEM",
                null,
                "Reporting",
                "file.asset.accessed",
                "file_asset",
                "FILE-1",
                null,
                AuditOutcome.SUCCESS,
                null,
                Instant.EPOCH,
                "test",
                null,
                null,
                AuditPayloadSensitivity.SECRET_REF,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditRetentionClass.REGULATED,
                null,
                Map.of("fileCode", "FILE-1", "sourceAction", "internal_artifact_direct_created", "executionReference", "REPORT_SNAPSHOT:9"));
            var payload = event.payload();
            var valid = envelope(payload, Map.of("executionScope", "APP", "sourceAppId", Long.toString(app), "tenantId", "3", "actorType", "SYSTEM", "executionReference", "REPORT_SNAPSHOT:9"));
            var record = new AuditRecordEventMapper().toRecord(valid);
            assertThat(record.actorId()).isNull(); assertThat(record.sourceAppId()).isEqualTo(app);
            assertThat(record.payload()).containsEntry("executionReference", "REPORT_SNAPSHOT:9");
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(payload, Map.of("sourceAppId", "999", "tenantId", "3"))))
                    .isInstanceOf(IllegalArgumentException.class);
            var missingReference = new LinkedHashMap<>(payload); missingReference.put("payload", Map.of());
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(missingReference, valid.context())))
                    .isInstanceOf(IllegalArgumentException.class);
            var user = new LinkedHashMap<>(payload); user.put("actorType", "SYS_USER");
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(user, valid.context())))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void registeredActorCannotRecoverScopeOrIdentityFromPayload() {
        var payload = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                2L,
                3L,
                "SYS_USER",
                4L,
                "User",
                "test.action",
                "test_resource",
                "5",
                null,
                AuditOutcome.SUCCESS,
                null,
                Instant.EPOCH,
                "test",
                null,
                null,
                AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.NONE,
                AuditRetentionClass.OPERATIONAL,
                null,
                Map.of()).payload();
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(payload, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(payload,
                Map.of("executionScope", "APP", "sourceAppId", "99", "tenantId", "3", "actorType", "SYS_USER", "actorId", "4"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(payload,
                Map.of("executionScope", "APP", "sourceAppId", "2", "tenantId", "3", "actorType", "SYS_USER", "actorId", "99"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void preservesRealSystemAndAnonymousExecutionReferencesEvenWhenPayloadPersistenceIsNone() {
        for (var scope : io.saasforge.security.ExecutionScope.values()) {
            for (String actorType : new String[]{"SYSTEM", "ANONYMOUS"}) {
                Long app = scope == io.saasforge.security.ExecutionScope.APP ? 83L : null;
                Long tenant = scope == io.saasforge.security.ExecutionScope.APP ? 3L : 1L;
                var event = new AuditRecordEvent(scope, app, tenant, actorType, null, null,
                        "test.execution", "test_resource", "1", null, AuditOutcome.SUCCESS, null,
                        Instant.EPOCH, "trace-1", null, null, AuditPayloadSensitivity.INTERNAL,
                        AuditPayloadPersistencePolicy.NONE, AuditRetentionClass.OPERATIONAL, null,
                        Map.of("executionReference", "public-request:test-1"));
                var record = new AuditRecordEventMapper().toRecord(envelope(event.payload(), event.eventContext().values()));
                assertThat(record.executionScope()).isEqualTo(scope);
                assertThat(record.sourceAppId()).isEqualTo(app);
                assertThat(record.actorType()).isEqualTo(actorType);
                assertThat(record.actorId()).isNull();
                assertThat(record.executionReference()).isEqualTo("public-request:test-1");
                assertThat(record.payload()).isEmpty();
                var forged = new LinkedHashMap<>(event.eventContext().values());
                forged.put("actorType", actorType.equals("ANONYMOUS") ? "SYSTEM" : "ANONYMOUS");
                assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(event.payload(), forged)))
                        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trusted");
            }
        }
    }

    @Test
    void rejectsOldUnknownAndForgedSourceContracts() {
        var event = new AuditRecordEvent(io.saasforge.security.ExecutionScope.APP,
                9007199254740993L, 3L, "SYS_USER", 4L, "User", "test.action", "test_resource", "5",
                null, AuditOutcome.SUCCESS, null, Instant.EPOCH, "test", null, null,
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.NONE,
                AuditRetentionClass.OPERATIONAL, null, Map.of());
        assertThat(new AuditRecordEventMapper().toRecord(envelope(event.payload(), event.eventContext().values())).sourceAppId())
                .isEqualTo(9007199254740993L);
        for (int version : new int[]{1, 3}) {
            var stale = new EventEnvelope("audit-test", "audit.recorded", version, "test_resource", "5",
                    Instant.EPOCH, event.payload(), event.eventContext().values());
            assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(stale))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("schema");
        }
        var forged = new LinkedHashMap<>(event.payload());
        forged.put("sourceAppId", 9007199254740995L);
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(forged, event.eventContext().values())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trusted");
        var legacy = new LinkedHashMap<>(event.payload());
        legacy.remove("sourceAppId");
        legacy.put("appId", 9007199254740993L);
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(legacy, event.eventContext().values())))
                .isInstanceOf(IllegalArgumentException.class);
        var fractional = new LinkedHashMap<>(event.payload());
        fractional.put("tenantId", 3.5D);
        assertThatThrownBy(() -> new AuditRecordEventMapper().toRecord(envelope(fractional, event.eventContext().values())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static EventEnvelope envelope(Map<String,Object> payload, Map<String,String> context) {
        return new EventEnvelope("audit-test", "audit.recorded", 2, "file_asset", "FILE-1", Instant.EPOCH, payload, context);
    }
}
