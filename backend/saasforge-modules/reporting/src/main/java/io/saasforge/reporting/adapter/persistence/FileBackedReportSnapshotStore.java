package io.saasforge.reporting.adapter.persistence;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static io.saasforge.reporting.adapter.persistence.ReportSnapshotFiles.sha256;

public final class FileBackedReportSnapshotStore implements ReportSnapshotStore {

    static final String CONTENT_TYPE = "application/json+gzip";
    private static final int ROWS_PER_CHUNK = 10_000;

    private final ReportCanonicalJson canonicalJson;
    private final ReportSnapshotFiles externalFiles;

    public FileBackedReportSnapshotStore(ReportCanonicalJson canonicalJson, ReportFilePort files) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.externalFiles = new ReportSnapshotFiles(canonicalJson, files);
    }

    @Override
    public StoredPayload store(ReportSnapshotPayload payload, SnapshotWriteRequest request) {
        return store(payload, request, ignored -> { });
    }

    @Override
    public long estimateExternalPayloadCount(ReportSnapshotPayload payload, SnapshotWriteRequest request) {
        ReportSnapshotPayload requiredPayload = Objects.requireNonNull(payload, "payload");
        SnapshotWriteRequest requiredRequest = Objects.requireNonNull(request, "request");
        byte[] encodedPayload = encode(requiredPayload);
        if (encodedPayload.length <= requiredRequest.inlineCeilingBytes()) {
            return 0L;
        }
        return externalPayloadCount(requiredPayload);
    }

    @Override
    public StoredPayload store(ReportSnapshotPayload payload, SnapshotWriteRequest request,
                               Consumer<ReportSnapshotExternalPayload> completedExternalPayload) {
        ReportSnapshotPayload requiredPayload = Objects.requireNonNull(payload, "payload");
        SnapshotWriteRequest requiredRequest = Objects.requireNonNull(request, "request");
        Consumer<ReportSnapshotExternalPayload> requiredCallback = Objects.requireNonNull(
                completedExternalPayload, "completedExternalPayload");
        byte[] encodedPayload = encode(requiredPayload);
        if (encodedPayload.length <= requiredRequest.inlineCeilingBytes()) {
            return new StoredPayload(ReportSnapshotStorageType.INLINE, requiredPayload, List.of(), encodedPayload,
                    sha256(encodedPayload), encodedPayload.length);
        }

        Map<String, ReportSlotResult> retainedSlots = new LinkedHashMap<>();
        Map<String, ReportRepeatRegionResult> retainedRegions = new LinkedHashMap<>();
        requiredPayload.regionResults().forEach((key, region) ->
                retainedRegions.put(key, ReportSnapshotRows.lightweightRegion(region)));
        List<ReportSnapshotExternalPayload> externalPayloads = new ArrayList<>();
        Set<String> externalizedRegionKeys = new HashSet<>();
        for (Map.Entry<String, ReportSlotResult> entry : requiredPayload.slotResults().entrySet()) {
            ReportSlotResult slot = entry.getValue();
            if (slot.type() != ReportSlotType.TABLE || !isExternalizable(slot.value())) {
                retainedSlots.put(entry.getKey(), ReportSnapshotRows.retainSlot(canonicalJson, slot, requiredPayload.slotResults()));
                continue;
            }
            writeChunks(requiredRequest, entry.getKey(), ReportSnapshotExternalPayloadKind.SLOT,
                    slot.value(), externalPayloads, requiredCallback);
            retainedSlots.put(entry.getKey(), ReportSnapshotRows.lightweightSlot(canonicalJson, slot));
            if (slot.value() instanceof ReportRepeatRegionResult region) {
                externalizedRegionKeys.add(region.regionKey());
            }
        }
        for (Map.Entry<String, ReportRepeatRegionResult> entry : requiredPayload.regionResults().entrySet()) {
            if (externalizedRegionKeys.contains(entry.getKey())) {
                continue;
            }
            ReportRepeatRegionResult region = entry.getValue();
            writeChunks(requiredRequest, entry.getKey(), ReportSnapshotExternalPayloadKind.REGION,
                    region, externalPayloads, requiredCallback);
        }
        if (externalPayloads.isEmpty()) {
            throw new ReportingRuntimeException(ReportingErrorCode.LIMIT_EXCEEDED,
                    "REPORT_SNAPSHOT_INLINE_LIMIT_EXCEEDED");
        }
        ReportSnapshotPayload manifestPayload = new ReportSnapshotPayload(requiredPayload.cellValues(), retainedRegions,
                retainedSlots);
        byte[] encodedManifestPayload = canonicalJson.write(manifestPayload).getBytes(StandardCharsets.UTF_8);
        return new StoredPayload(ReportSnapshotStorageType.FILE_BACKED, null, externalPayloads,
                encodedManifestPayload, sha256(encodedPayload), encodedPayload.length);
    }

    private byte[] encode(ReportSnapshotPayload payload) {
        return canonicalJson.write(payload).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public ReportSnapshotPayload readPayload(ReportResultSnapshot snapshot) {
        return readPayload(snapshot, null);
    }

    @Override
    public ReportSnapshotPayload readExportPayload(ReportResultSnapshot snapshot, ReportExportAttempt attempt) {
        return readPayload(snapshot, Objects.requireNonNull(attempt, "attempt"));
    }

    private ReportSnapshotPayload readPayload(ReportResultSnapshot snapshot, ReportExportAttempt attempt) {
        ReportResultSnapshot required = Objects.requireNonNull(snapshot, "snapshot");
        if (required.storageType() == ReportSnapshotStorageType.INLINE) {
            if (required.payload() == null) corrupt();
            return required.payload();
        }
        if (required.storageType() != ReportSnapshotStorageType.FILE_BACKED) corrupt();
        ReportSnapshotPayload manifestPayload = ReportSnapshotPayloadHydrator.hydrate(canonicalJson,
                required.manifest().manifestPayload());
        Map<String, ReportRepeatRegionResult> regions = new LinkedHashMap<>(manifestPayload.regionResults());
        Map<String, ReportSlotResult> slots = new LinkedHashMap<>(manifestPayload.slotResults());
        for (Map.Entry<String, ReportSlotResult> entry : new LinkedHashMap<>(slots).entrySet()) {
            List<ReportSnapshotExternalPayload> chunks = chunks(required, entry.getKey(), ReportSnapshotExternalPayloadKind.SLOT);
            if (chunks.isEmpty()) continue;
            Object value = readChunks(required, entry.getValue().value(), chunks, attempt);
            slots.put(entry.getKey(), new ReportSlotResult(entry.getKey(), ReportSlotType.TABLE, value));
            if (value instanceof ReportRepeatRegionResult region) regions.put(region.regionKey(), region);
        }
        for (String key : new ArrayList<>(regions.keySet())) {
            List<ReportSnapshotExternalPayload> chunks = chunks(required, key, ReportSnapshotExternalPayloadKind.REGION);
            if (!chunks.isEmpty()) {
                regions.put(key, (ReportRepeatRegionResult) readChunks(required, regions.get(key), chunks, attempt));
            }
        }
        ReportSnapshotRows.restoreCharts(canonicalJson, slots);
        ReportSnapshotPayload reconstructed = new ReportSnapshotPayload(
                manifestPayload.cellValues(), regions, slots);
        if (!sha256(canonicalJson.write(reconstructed).getBytes(StandardCharsets.UTF_8))
                .equals(required.payloadDigest())) {
            corrupt();
        }
        return reconstructed;
    }

    @Override
    public ReportSnapshotPayload readViewerPayload(ReportResultSnapshot snapshot) {
        ReportResultSnapshot required = Objects.requireNonNull(snapshot, "snapshot");
        if (required.storageType() != ReportSnapshotStorageType.FILE_BACKED) {
            return ReportSnapshotRows.viewer(canonicalJson, readPayload(required));
        }
        return ReportSnapshotRows.viewer(canonicalJson, required.manifest().manifestPayload());
    }

    @Override
    public ReportRegionPage pageRegion(ReportResultSnapshot snapshot, String regionKey, int pageNo, int pageSize) {
        ReportSnapshotRows.validatePage(regionKey, pageNo, pageSize);
        Objects.requireNonNull(snapshot, "snapshot");
        List<ReportSnapshotExternalPayload> descriptors = chunks(snapshot, regionKey, ReportSnapshotExternalPayloadKind.REGION);
        if (descriptors.isEmpty() && snapshot.storageType() == ReportSnapshotStorageType.FILE_BACKED) {
            ReportSnapshotPayload metadata = ReportSnapshotPayloadHydrator.hydrate(canonicalJson, snapshot.manifest().manifestPayload());
            for (ReportSlotResult slot : metadata.slotResults().values()) {
                if (slot.value() instanceof ReportRepeatRegionResult region && region.regionKey().equals(regionKey)) {
                    descriptors = chunks(snapshot, slot.slotKey(), ReportSnapshotExternalPayloadKind.SLOT);
                    if (!descriptors.isEmpty()) break;
                }
            }
        }
        if (!descriptors.isEmpty()) {
            ReportSlotPage page = pageChunks(snapshot, descriptors, pageNo, pageSize);
            List<ReportRepeatRowResult> rows = page.items().stream().map(value -> {
                if (value instanceof ReportRepeatRowResult row) return row;
                throw ReportSnapshotRows.corrupt();
            }).toList();
            return new ReportRegionPage(rows, page.total(), pageNo, pageSize);
        }
        ReportRepeatRegionResult region = readPayload(snapshot).regionResults().get(regionKey);
        if (region == null) throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        return new ReportRegionPage(ReportSnapshotRows.page(region.rows(), pageNo, pageSize),
                region.rows().size(), pageNo, pageSize);
    }

    @Override
    public ReportSlotPage pageTable(ReportResultSnapshot snapshot, String slotKey, int pageNo, int pageSize) {
        if (slotKey == null || slotKey.isBlank()) invalidRequest();
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) invalidRequest();
        ReportResultSnapshot required = Objects.requireNonNull(snapshot, "snapshot");
        List<ReportSnapshotExternalPayload> chunks = chunks(required, slotKey, ReportSnapshotExternalPayloadKind.SLOT);
        if (!chunks.isEmpty()) return pageChunks(required, chunks, pageNo, pageSize);
        ReportSlotResult slot = readPayload(required).slotResults().get(slotKey);
        if (slot == null) throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        if (slot.type() != ReportSlotType.TABLE) invalidRequest();
        List<?> rows = rows(slot.value());
        long requestedOffset = (long) (pageNo - 1) * pageSize;
        int from = requestedOffset >= rows.size() ? rows.size() : (int) requestedOffset;
        int to = Math.min(rows.size(), from + pageSize);
        return new ReportSlotPage(rows.subList(from, to), rows.size(), pageNo, pageSize);
    }

    private void writeChunks(SnapshotWriteRequest request, String key, ReportSnapshotExternalPayloadKind kind,
                             Object value, List<ReportSnapshotExternalPayload> descriptors,
                             Consumer<ReportSnapshotExternalPayload> completed) {
        int size = ReportSnapshotRows.rows(value).size();
        for (int offset = 0; offset < Math.max(1, size); offset += ROWS_PER_CHUNK) {
            int to = Math.min(size, offset + ROWS_PER_CHUNK);
            Object part = ReportSnapshotRows.slice(value, offset, to);
            Object encoded = kind == ReportSnapshotExternalPayloadKind.SLOT
                    ? new ReportSlotResult(key, ReportSlotType.TABLE, part) : part;
            ReportSnapshotExternalPayload descriptor = externalFiles.write(request, key, kind, encoded, to - offset, offset);
            descriptors.add(descriptor);
            completed.accept(descriptor);
        }
    }

    private List<ReportSnapshotExternalPayload> chunks(ReportResultSnapshot snapshot, String key,
                                                      ReportSnapshotExternalPayloadKind kind) {
        if (snapshot.storageType() != ReportSnapshotStorageType.FILE_BACKED) return List.of();
        List<ReportSnapshotExternalPayload> chunks = snapshot.manifest().externalPayloads().stream()
                .filter(value -> value.kind() == kind && value.slotKey().equals(key))
                .sorted(java.util.Comparator.comparingLong(ReportSnapshotExternalPayload::rowOffset)).toList();
        long offset = 0;
        for (ReportSnapshotExternalPayload descriptor : chunks) {
            if (descriptor.rowOffset() != offset || (chunks.size() > 1 && descriptor.rowCount() == 0)) corrupt();
            offset += descriptor.rowCount();
        }
        if (!chunks.isEmpty()) {
            ReportSnapshotPayload metadata = snapshot.manifest().manifestPayload();
            Object value;
            if (kind == ReportSnapshotExternalPayloadKind.REGION) {
                value = metadata.regionResults().get(key);
            } else {
                ReportSlotResult slot = metadata.slotResults().get(key);
                value = slot == null ? null : ReportSnapshotPayloadHydrator.hydrateTableValue(canonicalJson, slot.value());
            }
            Integer expectedRows = value instanceof ReportTable table ? table.rowCount()
                    : value instanceof ReportRepeatRegionResult region ? region.rowCount() : null;
            if (expectedRows == null || expectedRows.longValue() != offset) corrupt();
        }
        return chunks;
    }

    private Object readChunks(ReportResultSnapshot snapshot, Object metadata,
                              List<ReportSnapshotExternalPayload> chunks, ReportExportAttempt attempt) {
        return ReportSnapshotRows.merge(metadata, chunks.stream().map(chunk -> readChunk(snapshot, chunk, attempt)).toList());
    }

    private Object readChunk(ReportResultSnapshot snapshot, ReportSnapshotExternalPayload descriptor,
            ReportExportAttempt attempt) {
        Object value = descriptor.kind() == ReportSnapshotExternalPayloadKind.SLOT
                ? ReportSnapshotPayloadHydrator.hydrateTableValue(canonicalJson,
                        externalFiles.read(snapshot, descriptor, ReportSlotResult.class, attempt).value())
                : externalFiles.read(snapshot, descriptor, ReportRepeatRegionResult.class, attempt);
        if (ReportSnapshotRows.rows(value).size() != descriptor.rowCount()) corrupt();
        return value;
    }

    private ReportSlotPage pageChunks(ReportResultSnapshot snapshot, List<ReportSnapshotExternalPayload> chunks,
                                     int pageNo, int pageSize) {
        long offset = (long) (pageNo - 1) * pageSize;
        long end = offset + pageSize;
        long total = chunks.getLast().rowOffset() + chunks.getLast().rowCount();
        List<Object> selected = new ArrayList<>();
        for (ReportSnapshotExternalPayload chunk : chunks) {
            long chunkEnd = chunk.rowOffset() + chunk.rowCount();
            if (chunk.rowOffset() >= end || chunkEnd <= offset) continue;
            List<?> rows = ReportSnapshotRows.rows(readChunk(snapshot, chunk, null));
            int from = (int) Math.max(0, offset - chunk.rowOffset());
            int to = (int) Math.min(rows.size(), end - chunk.rowOffset());
            selected.addAll(rows.subList(from, to));
        }
        return new ReportSlotPage(selected, total, pageNo, pageSize);
    }

    private List<?> rows(Object value) {
        Object hydrated = ReportSnapshotPayloadHydrator.hydrateTableValue(canonicalJson, value);
        if (hydrated instanceof ReportTable table) return table.rows();
        if (hydrated instanceof ReportRepeatRegionResult region) return region.rows();
        if (value instanceof ReportTable table) return table.rows();
        if (value instanceof ReportRepeatRegionResult region) return region.rows();
        corrupt();
        throw new IllegalStateException("unreachable");
    }

    private static boolean isExternalizable(Object value) {
        return value instanceof ReportTable || value instanceof ReportRepeatRegionResult;
    }

    private static long externalPayloadCount(ReportSnapshotPayload payload) {
        long count = 0L;
        Set<String> externalizedRegionKeys = new HashSet<>();
        for (Map.Entry<String, ReportSlotResult> entry : payload.slotResults().entrySet()) {
            ReportSlotResult slot = entry.getValue();
            if (slot.type() != ReportSlotType.TABLE || !isExternalizable(slot.value())) {
                continue;
            }
            count += chunkCount(rowCount(slot.value()));
            if (slot.value() instanceof ReportRepeatRegionResult region) {
                externalizedRegionKeys.add(region.regionKey());
            }
        }
        for (String regionKey : payload.regionResults().keySet()) {
            if (!externalizedRegionKeys.contains(regionKey)) {
                count += chunkCount(payload.regionResults().get(regionKey).rows().size());
            }
        }
        return count;
    }

    private static long chunkCount(long rows) {
        return Math.max(1L, (rows + ROWS_PER_CHUNK - 1) / ROWS_PER_CHUNK);
    }

    private static long rowCount(Object value) {
        if (value instanceof ReportTable table) return table.rows().size();
        if (value instanceof ReportRepeatRegionResult region) return region.rows().size();
        throw new IllegalArgumentException("external snapshot slot must be tabular");
    }

    private static void invalidRequest() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
    }

    private static void corrupt() {
        throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT, "REPORT_SNAPSHOT_CORRUPT");
    }
}
