package io.saasforge.reporting.adapter.persistence;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportSnapshotStore.SnapshotWriteRequest;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

final class ReportSnapshotFiles {

    private final ReportCanonicalJson json;
    private final ReportFilePort files;

    ReportSnapshotFiles(ReportCanonicalJson json, ReportFilePort files) {
        this.json = Objects.requireNonNull(json, "json");
        this.files = Objects.requireNonNull(files, "files");
    }

    <T> T read(ReportResultSnapshot snapshot, ReportSnapshotExternalPayload descriptor, Class<T> type,
            ReportExportAttempt attempt) {
        try {
            var source = attempt == null ? null : new ReportFilePort.ExportPayloadSource(attempt, descriptor);
            byte[] compressed = files.read(new ReportFilePort.ReadRequest(
                    snapshot.tenantId(), snapshot.sourceAppId(), snapshot.id(),
                    descriptor.fileCode(), descriptor.checksumSha256(), source));
            if (!sha256(compressed).equals(descriptor.checksumSha256())) throw ReportSnapshotRows.corrupt();
            return json.read(json.readTree(new String(gunzip(compressed), StandardCharsets.UTF_8)), type);
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT, "REPORT_SNAPSHOT_CORRUPT", exception);
        }
    }

    ReportSnapshotExternalPayload write(SnapshotWriteRequest request, String key,
                                         ReportSnapshotExternalPayloadKind kind, Object value,
                                         long rows, long rowOffset) {
        byte[] compressed = gzip(json.write(value).getBytes(StandardCharsets.UTF_8));
        String checksum = sha256(compressed);
        ReportFilePort.StoredFile file = files.save(new ReportFilePort.WriteRequest(
                request.sourceAppId(), request.tenantId(), request.snapshotId(),
                request.filenamePrefix() + "-" + kind.name().toLowerCase(Locale.ROOT)
                        + "-" + key + "-" + rowOffset + ".json.gz",
                FileBackedReportSnapshotStore.CONTENT_TYPE, checksum, compressed));
        return new ReportSnapshotExternalPayload(key, kind, file.fileCode(), file.contentType(), rows,
                file.byteSize(), file.checksumSha256(), rowOffset);
    }

    static String sha256(byte[] bytes) {
        return Sha256Digests.bytes(bytes);
    }

    private static byte[] gzip(byte[] input) {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream(); GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(input);
            gzip.finish();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("cannot compress report snapshot payload", exception);
        }
    }

    private static byte[] gunzip(byte[] input) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(input));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            gzip.transferTo(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT, "REPORT_SNAPSHOT_CORRUPT", exception);
        }
    }
}
