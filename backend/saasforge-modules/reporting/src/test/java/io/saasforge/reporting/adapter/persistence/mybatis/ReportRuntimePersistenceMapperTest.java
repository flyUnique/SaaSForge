package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExecutionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportResultSnapshotEntity;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportRuntimePersistenceMapperTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportRuntimePersistenceMapper mapper = new ReportRuntimePersistenceMapper(canonicalJson);

    @Test
    void runtimeJsonRoundTripsWithExactInstantsAndPayloadMetadata() {
        ReportExecution execution = queuedExecution(300L, 1L, 10L, "key-300");
        ReportResultSnapshot snapshot = inlineSnapshot(execution.start(700L, instant()).succeed(instant().plusSeconds(1)), 400L);

        ReportExecutionEntity executionEntity = mapper.toEntity(execution);
        ReportResultSnapshotEntity snapshotEntity = mapper.toEntity(snapshot);

        assertThat(mapper.toExecution(executionEntity)).isEqualTo(execution);
        var restoredSnapshot = mapper.toSnapshot(snapshotEntity);
        assertThat(restoredSnapshot.id()).isEqualTo(snapshot.id());
        assertThat(restoredSnapshot.manifest()).isEqualTo(snapshot.manifest());
        assertThat(restoredSnapshot.payload()).isEqualTo(snapshot.payload());
        assertThat(restoredSnapshot.payloadDigest()).isEqualTo(snapshot.payloadDigest());
        assertThat(restoredSnapshot.encodedPayloadBytes()).isEqualTo(snapshot.encodedPayloadBytes());
        assertThat(snapshotEntity.getPayloadDigest()).isEqualTo(snapshot.payloadDigest());
        assertThat(snapshotEntity.getEncodedPayloadBytes()).isEqualTo(snapshot.encodedPayloadBytes());
    }

    @Test
    void inlineSnapshotRoundTripRestoresTypedTableSlotValues() {
        ReportExecution execution = queuedExecution(304L, 1L, 10L, "key-304")
                .start(700L, instant()).succeed(instant().plusSeconds(1));
        ReportRepeatRegionResult region = new ReportRepeatRegionResult("sales_region",
                List.of(new ReportRepeatRowResult(0, ReportScalar.text("s1"),
                        Map.of("id", ReportScalar.text("s1")),
                        Map.of("amount", ReportScalar.number("42")))),
                List.of(), Map.of("total", ReportScalar.number("42")));
        ReportTable table = new ReportTable(List.of(
                new ReportColumn("id", ReportValueType.TEXT),
                new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(new ReportRow(Map.of(
                        "id", ReportScalar.text("s1"),
                        "amount", ReportScalar.number("42")))));
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("total", ReportScalar.number("42")),
                Map.of("sales_region", region),
                Map.of(
                        "sales_cells_slot", new ReportSlotResult("sales_cells_slot", ReportSlotType.CELL_RANGE,
                                new ReportCellRangeSlotValue("sales_total_label", "sales_total",
                                        Map.of("sales_total", ReportScalar.number("42")))),
                        "sales_region_slot", new ReportSlotResult("sales_region_slot", ReportSlotType.TABLE, region),
                        "sales_table_slot", new ReportSlotResult("sales_table_slot", ReportSlotType.TABLE, table)));
        byte[] encodedPayload = canonicalJson.write(payload).getBytes(StandardCharsets.UTF_8);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, execution.id(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.sourceAppId(), execution.tenantId(), digest('e'),
                execution.compiledPlanDigest(), execution.parameterDigest(), execution.dataScopeDigest(),
                execution.securityDigest(), "report-compiler-v1", instant(), ZoneId.of("UTC"), Locale.ROOT,
                Map.of("sales", "stamp"), Map.of("sales_region", List.of("amount")), Map.of(), encodedPayload.length);
        ReportResultSnapshot snapshot = ReportResultSnapshot.inline(404L, execution, manifest, payload,
                encodedPayload, instant().plusSeconds(2), 5 * 1024 * 1024);

        ReportResultSnapshot restored = mapper.toSnapshot(mapper.toEntity(snapshot));

        assertThat(restored.payload().slotResults().get("sales_region_slot").value())
                .isInstanceOf(ReportRepeatRegionResult.class);
        assertThat(restored.payload().slotResults().get("sales_table_slot").value())
                .isInstanceOf(ReportTable.class);
        assertThat(restored.payload().slotResults().get("sales_cells_slot").value())
                .isInstanceOf(ReportCellRangeSlotValue.class);
        assertThat(restored.payload()).isEqualTo(payload);
    }

    @Test
    void inlineSnapshotRestorePreservesPersistedDigestAndBytesWhenStoredJsonTextChangesShape() {
        ReportResultSnapshot snapshot = inlineSnapshot(queuedExecution(305L, 1L, 10L, "key-305")
                .start(700L, instant()).succeed(instant().plusSeconds(1)), 405L);
        ReportResultSnapshotEntity entity = mapper.toEntity(snapshot);
        long storedBytes = snapshot.encodedPayloadBytes() + 1024;
        String storedDigest = digest('p');
        entity.setManifestJson(entity.getManifestJson().replace(
                "\"encodedPayloadBytes\":" + snapshot.encodedPayloadBytes(),
                "\"encodedPayloadBytes\":" + storedBytes));
        entity.setPayloadDigest(storedDigest);

        ReportResultSnapshot restored = mapper.toSnapshot(entity);

        assertThat(restored.payload()).isEqualTo(snapshot.payload());
        assertThat(restored.payloadDigest()).isEqualTo(storedDigest);
        assertThat(restored.encodedPayloadBytes()).isEqualTo(storedBytes);
    }

    @Test
    void oversizedOrMalformedStoredRuntimeJsonFailsClosed() {
        ReportExecutionEntity execution = mapper.toEntity(queuedExecution(300L, 1L, 10L, "key-300"));
        execution.setParameterJson("{" + "\"value\":\"" + "x".repeat(64 * 1024) + "\"}");

        assertThatThrownBy(() -> mapper.toExecution(execution))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode").isEqualTo(ReportingErrorCode.SNAPSHOT_CORRUPT);

        ReportResultSnapshotEntity snapshot = mapper.toEntity(inlineSnapshot(
                queuedExecution(300L, 1L, 10L, "key-300").start(700L, instant()).succeed(instant().plusSeconds(1)), 400L));
        snapshot.setResultPayloadJson("{");

        assertThatThrownBy(() -> mapper.toSnapshot(snapshot))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode").isEqualTo(ReportingErrorCode.SNAPSHOT_CORRUPT);

        ReportResultSnapshotEntity oversizedManifest = mapper.toEntity(inlineSnapshot(
                queuedExecution(301L, 1L, 10L, "key-301").start(700L, instant()).succeed(instant().plusSeconds(1)), 401L));
        oversizedManifest.setManifestJson("{\"value\":\"" + "x".repeat(1024 * 1024) + "\"}");

        assertThatThrownBy(() -> mapper.toSnapshot(oversizedManifest))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode").isEqualTo(ReportingErrorCode.SNAPSHOT_CORRUPT);

        ReportResultSnapshotEntity oversizedPayload = mapper.toEntity(inlineSnapshot(
                queuedExecution(302L, 1L, 10L, "key-302").start(700L, instant()).succeed(instant().plusSeconds(1)), 402L));
        oversizedPayload.setResultPayloadJson("{\"value\":\"" + "x".repeat(5 * 1024 * 1024) + "\"}");

        assertThatThrownBy(() -> mapper.toSnapshot(oversizedPayload))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode").isEqualTo(ReportingErrorCode.SNAPSHOT_CORRUPT);
    }

    @Test
    void fileBackedSnapshotDoesNotDeserializeStaleInlinePayload() {
        ReportExecution execution = queuedExecution(303L, 1L, 10L, "key-303")
                .start(700L, instant()).succeed(instant().plusSeconds(1));
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, execution.id(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.sourceAppId(), execution.tenantId(), digest('e'),
                execution.compiledPlanDigest(), execution.parameterDigest(), execution.dataScopeDigest(),
                execution.securityDigest(), "report-compiler-v1", instant(), ZoneId.of("UTC"), Locale.ROOT,
                Map.of("sales", "stamp"), Map.of("sales_lines", List.of("amount")), Map.of(),
                List.of(new ReportSnapshotExternalPayload("sales_lines", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, "FILE-001", "application/json+gzip", 2L, 100L, digest('f'), 0L)), new ReportSnapshotPayload(Map.of(), Map.of(), Map.of()), 200L);
        ReportResultSnapshot snapshot = ReportResultSnapshot.fileBacked(403L, execution, manifest, digest('g'),
                instant().plusSeconds(2));
        ReportResultSnapshotEntity entity = mapper.toEntity(snapshot);
        entity.setResultPayloadJson("{");

        ReportResultSnapshot restored = mapper.toSnapshot(entity);

        assertThat(restored.storageType().name()).isEqualTo("FILE_BACKED");
        assertThat(restored.payload()).isNull();
        assertThat(restored.payloadDigest()).isEqualTo(digest('g'));
    }

    static ReportExecution queuedExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey) {
        return ReportExecution.queue(id, sourceAppId, tenantId, 100L, 200L, 98L, 99L, 700L, idempotencyKey,
                ReportTriggerType.MANUAL, new ReportParameterEnvelope(Map.of("period", ReportScalar.text("2026-08"))), digest('a'), digest('b'), digest('c'), digest('d'), instant(), 900L);
    }

    static ReportResultSnapshot inlineSnapshot(ReportExecution execution, Long snapshotId) {
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of("total", ReportScalar.number("42")), Map.of(), Map.of());
        byte[] encodedPayload = new ReportCanonicalJson().write(payload).getBytes(StandardCharsets.UTF_8);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, execution.id(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.sourceAppId(), execution.tenantId(), digest('e'), execution.compiledPlanDigest(),
                execution.parameterDigest(), execution.dataScopeDigest(), execution.securityDigest(), "report-compiler-v1", instant(),
                ZoneId.of("UTC"), Locale.ROOT, Map.of("sales", "stamp"), Map.of("total", List.of("value")), Map.of(), encodedPayload.length);
        return ReportResultSnapshot.inline(snapshotId, execution, manifest, payload, encodedPayload, instant().plusSeconds(2), 5 * 1024 * 1024);
    }

    static Instant instant() {
        return Instant.parse("2026-08-22T00:00:00.123456Z");
    }

    static String digest(char character) {
        return String.valueOf(character).repeat(64);
    }
}
