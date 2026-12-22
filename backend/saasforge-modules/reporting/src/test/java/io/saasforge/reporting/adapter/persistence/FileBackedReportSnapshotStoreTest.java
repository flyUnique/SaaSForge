package io.saasforge.reporting.adapter.persistence;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportSnapshotStore.StoredPayload;
import io.saasforge.reporting.application.port.ReportSnapshotStore.SnapshotWriteRequest;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportChartSpec;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileBackedReportSnapshotStoreTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();

    @Test
    void chartReferencesDoNotDuplicateTableDetailsInTheNewManifest() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportSlotResult table = tableSlot("sales_lines", 20_005);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(), Map.of(
                "sales_lines", table,
                "chart", new ReportSlotResult("chart", ReportSlotType.CHART, new ReportChartSlotValue(
                        new ReportChartSpec("sales_lines", "description", List.of("description")), table.value()))));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot"));
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        assertThat(stored.encodedManifestPayload().length).isLessThan(5_000);
        ReportSnapshotPayload viewer = store.readViewerPayload(snapshot);
        assertThat(files.readCodes).isEmpty();
        ReportChartSlotValue chart = (ReportChartSlotValue) viewer.slotResults().get("chart").value();
        assertThat(((ReportTable) chart.tableValue()).rows()).isEmpty();
        assertThat(store.readPayload(snapshot)).isEqualTo(payload);
    }

    @Test
    void missingFinalChunkCannotSilentlyReduceTheReportedPageTotal() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        var payload = new ReportSnapshotPayload(Map.of(), Map.of(), Map.of("sales_lines", tableSlot("sales_lines", 20_005)));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot"));
        StoredPayload missing = new StoredPayload(stored.storageType(), null, stored.externalPayloads().subList(0, 2),
                stored.encodedManifestPayload(), stored.payloadDigest(), stored.encodedPayloadBytes());
        ReportResultSnapshot snapshot = fileBackedSnapshot(missing, manifestPayload(missing));

        assertThatThrownBy(() -> store.pageTable(snapshot, "sales_lines", 1, 100)).hasMessage("REPORT_SNAPSHOT_CORRUPT");
        assertThat(files.readCodes).isEmpty();
    }

    @Test
    void corruptedChunkBytesAreRejectedDuringPagingAndFullRead() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        var payload = new ReportSnapshotPayload(Map.of(), Map.of(), Map.of("sales_lines", tableSlot("sales_lines", 20_005)));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot"));
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));
        files.bytesByFileCode.get("FILE-2")[0] ^= 1;

        assertThat(store.pageTable(snapshot, "sales_lines", 1, 100).items()).hasSize(100);
        assertThatThrownBy(() -> store.pageTable(snapshot, "sales_lines", 101, 100)).hasMessage("REPORT_SNAPSHOT_CORRUPT");
        assertThatThrownBy(() -> store.readPayload(snapshot)).hasMessage("REPORT_SNAPSHOT_CORRUPT");
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void lightweightViewerPreservesSchemaCountsAndGroupAggregatesWithoutReadingDetailFiles() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportRepeatRegionResult region = groupedRegion(20_005);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of("title", ReportScalar.text("Report")),
                Map.of("lines", region), Map.of("sales_lines", tableSlot("sales_lines", 20_005)));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot"));
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        ReportSnapshotPayload viewer = store.readViewerPayload(snapshot);

        assertThat(files.readCodes).isEmpty();
        assertThat(viewer.cellValues()).containsEntry("title", ReportScalar.text("Report"));
        ReportTable table = (ReportTable) viewer.slotResults().get("sales_lines").value();
        assertThat(table.rows()).isEmpty();
        assertThat(table.columns()).containsExactly(new ReportColumn("description", ReportValueType.TEXT));
        assertThat(table.rowCount()).isEqualTo(20_005);
        assertThat(viewer.regionResults().get("lines").rows()).isEmpty();
        assertThat(viewer.regionResults().get("lines").totalRows()).isEqualTo(20_005);
        assertThat(viewer.regionResults().get("lines").groups()).allSatisfy(group -> assertThat(group.rows()).isEmpty());
        assertThat(viewer.regionResults().get("lines").groups().getFirst().rowCount()).isEqualTo(10_003);
        assertThat(viewer.regionResults().get("lines").groups().getFirst().aggregates())
                .containsEntry("total", ReportScalar.number("10003"));
        assertThat(store.readPayload(snapshot)).isEqualTo(payload);
    }

    @Test
    void regionPagesReadOnlyOverlappingChunksForBothStandaloneAndSlotBackedRegions() {
        for (boolean slotBacked : List.of(false, true)) {
            FakeReportFilePort files = new FakeReportFilePort();
            FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
            ReportRepeatRegionResult region = groupedRegion(20_005);
            ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of("lines", region), slotBacked
                    ? Map.of("sales_lines", new ReportSlotResult("sales_lines", ReportSlotType.TABLE, region)) : Map.of());
            StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot"));
            ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

            var page = store.pageRegion(snapshot, "lines", 102, 99);

            assertThat(page.total()).isEqualTo(20_005);
            assertThat(page.items()).hasSize(99).first().isEqualTo(region.rows().get(9999));
            assertThat(files.readCodes).containsExactly("FILE-1", "FILE-2");
            assertThatThrownBy(() -> store.pageRegion(snapshot, "missing", 1, 100)).hasMessage("REPORT_NOT_FOUND");
            assertThatThrownBy(() -> store.pageRegion(snapshot, "lines", 1, 101)).hasMessage("REPORT_INVALID_REQUEST");
        }
    }

    private static ReportRepeatRegionResult groupedRegion(int size) {
        List<ReportRepeatRowResult> rows = new ArrayList<>();
        List<ReportRepeatRowResult> even = new ArrayList<>();
        List<ReportRepeatRowResult> odd = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            var row = new ReportRepeatRowResult(index, ReportScalar.text("row-" + index),
                    Map.of("category", ReportScalar.text(index % 2 == 0 ? "even" : "odd")), Map.of());
            rows.add(row);
            (index % 2 == 0 ? even : odd).add(row);
        }
        return new ReportRepeatRegionResult("lines", rows, List.of(
                new ReportRepeatGroupResult(ReportScalar.text("even"), even, Map.of("total", ReportScalar.number("10003"))),
                new ReportRepeatGroupResult(ReportScalar.text("odd"), odd, Map.of("total", ReportScalar.number("10002")))),
                Map.of("total", ReportScalar.number("20005")));
    }

    @Test
    void tablePageReadsOnlyTheTwoChunksIntersectingTheRequestedRows() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(),
                Map.of("sales_lines", tableSlot("sales_lines", 20_005)));
        SnapshotWriteRequest request = new SnapshotWriteRequest(1L, 10L, 401L, 1L, "snapshot");
        StoredPayload stored = store.store(payload, request);
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        assertThat(store.pageTable(snapshot, "sales_lines", 102, 99).items())
                .hasSize(99)
                .first().isEqualTo(new ReportRow(Map.of("description", ReportScalar.text("row-9999"))));
        assertThat(files.readCodes).containsExactly("FILE-1", "FILE-2");
        files.readCodes.clear();
        assertThat(store.pageTable(snapshot, "sales_lines", Integer.MAX_VALUE, 100).items()).isEmpty();
        assertThat(files.readCodes).isEmpty();
        assertThat(store.readPayload(snapshot)).isEqualTo(payload);
    }

    @Test
    void oneHundredThousandRowsFitTheExistingExternalFileQuota() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(),
                Map.of("sales_lines", tableSlot("sales_lines", 100_000)));
        SnapshotWriteRequest request = new SnapshotWriteRequest(2L, 20L, 402L, 1L, "snapshot");

        long estimated = store.estimateExternalPayloadCount(payload, request);
        assertThat(estimated).isBetween(2L, 64L);
        assertThat(files.saved()).isEmpty();
        assertThat(store.store(payload, request).externalPayloads()).hasSize((int) estimated);
    }

    @Test
    void storeFallsBackToFileBackedWhenInlineLimitIsExceeded() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);

        StoredPayload stored = store.store(payloadWithRows(6_000), new SnapshotWriteRequest(
                1L, 1L, 401L, 5_242_880L, "report-snapshot-401"));

        assertThat(stored.storageType()).isEqualTo(ReportSnapshotStorageType.FILE_BACKED);
        assertThat(stored.inlinePayload()).isNull();
        assertThat(stored.externalPayloads()).extracting(ReportSnapshotExternalPayload::slotKey)
                .contains("sales_lines");
        assertThat(files.saved()).hasSize(1);
    }

    @Test
    void completedExternalWritesAreReportedBeforeALaterWriteFails() {
        FakeReportFilePort files = new FakeReportFilePort(2);
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        List<ReportSnapshotExternalPayload> completed = new ArrayList<>();
        Map<String, ReportSlotResult> slots = new LinkedHashMap<>();
        slots.put("sales_lines", tableSlot("sales_lines", 2));
        slots.put("purchase_lines", tableSlot("purchase_lines", 2));
        ReportSnapshotPayload payload = new ReportSnapshotPayload(Map.of(), Map.of(), slots);

        assertThatThrownBy(() -> store.store(payload, new SnapshotWriteRequest(
                1L, 1L, 401L, 1L, "report-snapshot-401"), completed::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("simulated file write failure");

        assertThat(files.saved()).hasSize(1);
        assertThat(completed).extracting(ReportSnapshotExternalPayload::slotKey).containsExactly("sales_lines");
    }

    @Test
    void estimatesExternalPayloadCountWithoutWritingFiles() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportRepeatRegionResult slotRegion = repeatRegion("slot_region");
        Map<String, ReportSlotResult> slots = new LinkedHashMap<>();
        slots.put("sales_lines", tableSlot("sales_lines", 2));
        slots.put("slot_region", new ReportSlotResult("slot_region", ReportSlotType.TABLE, slotRegion));
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("retained")),
                Map.of("slot_region", slotRegion, "standalone_region", repeatRegion("standalone_region")),
                slots);

        assertThat(store.estimateExternalPayloadCount(payload,
                new SnapshotWriteRequest(1L, 10L, 401L, 1_000_000L, "report-snapshot-401")))
                .isZero();
        assertThat(store.estimateExternalPayloadCount(payload,
                new SnapshotWriteRequest(1L, 10L, 401L, 1L, "report-snapshot-401")))
                .isEqualTo(3L);
        assertThat(files.saved()).isEmpty();

        StoredPayload stored = store.store(payload,
                new SnapshotWriteRequest(1L, 10L, 401L, 1L, "report-snapshot-401"));

        assertThat(stored.externalPayloads()).hasSize(3);
    }

    @Test
    void fileBackedPayloadRoundTripsAndPagesExternalTables() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("retained")), Map.of(),
                Map.of("sales_lines", tableSlot("sales_lines", 3)));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L,
                "report-snapshot-401"));

        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        assertThat(store.readPayload(snapshot).cellValues()).containsEntry("summary", ReportScalar.text("retained"));
        assertThat(store.pageTable(snapshot, "sales_lines", 2, 2).total()).isEqualTo(3);
        assertThat(store.pageTable(snapshot, "sales_lines", 2, 2).items())
                .singleElement()
                .isEqualTo(new ReportRow(Map.of("description", ReportScalar.text("row-2"))));
    }

    @Test
    void standaloneRepeatRegionIsExternalizedAndReconstructed() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportRepeatRegionResult region = new ReportRepeatRegionResult(
                "sales_lines",
                List.of(new ReportRepeatRowResult(
                        0, ReportScalar.text("line-1"),
                        Map.of("description", ReportScalar.text("first")), Map.of())),
                List.of(),
                Map.of("total", ReportScalar.number("1")));
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("retained")),
                Map.of("sales_lines", region),
                Map.of());

        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(
                1L, 10L, 401L, 1L, "report-snapshot-401"));
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        assertThat(stored.storageType()).isEqualTo(ReportSnapshotStorageType.FILE_BACKED);
        assertThat(stored.externalPayloads())
                .extracting(ReportSnapshotExternalPayload::slotKey)
                .containsExactly("sales_lines");
        assertThat(store.readPayload(snapshot)).isEqualTo(payload);
    }

    @Test
    void repeatRegionTableSlotIsExternalizedAndReconstructedWithoutDigestDrift() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportRepeatRegionResult region = repeatRegion("sales_lines");
        ReportSlotResult slot = new ReportSlotResult("sales_lines", ReportSlotType.TABLE, region);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("retained")),
                Map.of("sales_lines", region),
                Map.of("sales_lines", slot));

        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(
                1L, 10L, 401L, 1L, "report-snapshot-401"));
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, manifestPayload(stored));

        assertThat(store.readPayload(snapshot)).isEqualTo(payload);
        assertThat(store.pageTable(snapshot, "sales_lines", 1, 100).items())
                .singleElement()
                .isEqualTo(region.rows().getFirst());
    }

    @Test
    void retainedManifestPayloadTamperingFailsTheFullPayloadDigestCheck() {
        FakeReportFilePort files = new FakeReportFilePort();
        FileBackedReportSnapshotStore store = new FileBackedReportSnapshotStore(canonicalJson, files);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("original")), Map.of(),
                Map.of("sales_lines", tableSlot("sales_lines", 2)));
        StoredPayload stored = store.store(payload, new SnapshotWriteRequest(1L, 10L, 401L, 1L,
                "report-snapshot-401"));
        ReportSnapshotPayload tampered = new ReportSnapshotPayload(
                Map.of("summary", ReportScalar.text("tampered")), Map.of(), Map.of());
        ReportResultSnapshot snapshot = fileBackedSnapshot(stored, tampered);

        assertThatThrownBy(() -> store.readPayload(snapshot))
                .isInstanceOf(io.saasforge.reporting.application.common.ReportingRuntimeException.class)
                .hasMessage("REPORT_SNAPSHOT_CORRUPT");
    }

    private static ReportSnapshotPayload payloadWithRows(int rowCount) {
        List<ReportRow> rows = new ArrayList<>(rowCount);
        for (int index = 0; index < rowCount; index++) {
            rows.add(new ReportRow(Map.of("description", ReportScalar.text("x".repeat(1_000)))));
        }
        ReportTable table = new ReportTable(
                List.of(new ReportColumn("description", ReportValueType.TEXT)), rows);
        return new ReportSnapshotPayload(Map.of(), Map.of(), Map.of(
                "sales_lines", new ReportSlotResult("sales_lines", ReportSlotType.TABLE, table)));
    }

    private static ReportSlotResult tableSlot(String slotKey, int rows) {
        List<ReportRow> values = new ArrayList<>();
        for (int index = 0; index < rows; index++) {
            values.add(new ReportRow(Map.of("description", ReportScalar.text("row-" + index))));
        }
        return new ReportSlotResult(slotKey, ReportSlotType.TABLE, new ReportTable(
                List.of(new ReportColumn("description", ReportValueType.TEXT)), values));
    }

    private static ReportRepeatRegionResult repeatRegion(String regionKey) {
        return new ReportRepeatRegionResult(
                regionKey,
                List.of(new ReportRepeatRowResult(
                        0, ReportScalar.text(regionKey + "-0"),
                        Map.of("description", ReportScalar.text(regionKey)), Map.of())),
                List.of(),
                Map.of("total", ReportScalar.number("1")));
    }

    private ReportSnapshotPayload manifestPayload(StoredPayload stored) {
        return canonicalJson.read(canonicalJson.readTree(
                new String(stored.encodedManifestPayload(), StandardCharsets.UTF_8)), ReportSnapshotPayload.class);
    }

    private static ReportResultSnapshot fileBackedSnapshot(StoredPayload stored,
                                                            ReportSnapshotPayload manifestPayload) {
        Instant now = Instant.parse("2026-08-22T08:00:00Z");
        ReportExecution execution = ReportExecution.queue(300L, 1L, 10L, 100L, 200L, 17L, 17L, 700L,
                "snapshot-test", ReportTriggerType.MANUAL, new ReportParameterEnvelope(Map.of()),
                "parameters", "scope", "security", "plan", now, 900L).start(700L, now).succeed(now);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(1, execution.id(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.sourceAppId(), execution.tenantId(), "definition", "plan",
                "parameters", "scope", "security", "report-compiler-v1", now, ZoneId.of("UTC"), Locale.ROOT,
                Map.of(), Map.of("sales_lines", List.of("description")), Map.of(), stored.externalPayloads(),
                manifestPayload, stored.encodedPayloadBytes());
        return ReportResultSnapshot.fileBacked(401L, execution, manifest, stored.payloadDigest(), now);
    }

    private static final class FakeReportFilePort implements ReportFilePort {

        private final List<StoredFile> saved = new ArrayList<>();
        private final Map<String, byte[]> bytesByFileCode = new LinkedHashMap<>();
        private final List<String> readCodes = new ArrayList<>();
        private final int failAtSave;

        private FakeReportFilePort() {
            this(Integer.MAX_VALUE);
        }

        private FakeReportFilePort(int failAtSave) {
            this.failAtSave = failAtSave;
        }

        @Override
        public StoredFile save(WriteRequest request) {
            if (saved.size() + 1 == failAtSave) throw new IllegalStateException("simulated file write failure");
            StoredFile file = new StoredFile("FILE-" + (saved.size() + 1), request.contentType(),
                    request.bytes().length, request.checksumSha256());
            saved.add(file);
            bytesByFileCode.put(file.fileCode(), request.bytes());
            return file;
        }

        @Override
        public void deleteSnapshotPayload(DeleteRequest request) {
            throw new UnsupportedOperationException("retention is outside this file fixture");
        }

        @Override
        public byte[] read(ReadRequest request) {
            readCodes.add(request.fileCode());
            return bytesByFileCode.get(request.fileCode()).clone();
        }

        List<StoredFile> saved() {
            return List.copyOf(saved);
        }
    }
}
