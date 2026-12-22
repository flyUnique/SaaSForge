package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportResultSnapshotTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Test
    void inlineSnapshotRejectsPayloadAboveItsBound() {
        byte[] encodedPayload = encodedPayload(101);
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifest(encodedPayload), payload(), encodedPayload, NOW, 100L))
                .hasMessage("inline snapshot exceeds 100 bytes");
    }

    @Test
    void inlineSnapshotComputesDigestAndByteCountFromEncodedPayload() {
        byte[] encodedPayload = "encoded snapshot payload".getBytes(StandardCharsets.UTF_8);

        ReportResultSnapshot snapshot = ReportResultSnapshot.inline(
                900L, succeededExecution(), manifest(encodedPayload), payload(), encodedPayload, NOW, 100L);

        assertThat(snapshot.payloadDigest()).isEqualTo(sha256(encodedPayload));
        assertThat(snapshot.payloadDigest()).isNotEqualTo("spoofed-digest");
        assertThat(snapshot.encodedPayloadBytes()).isEqualTo(encodedPayload.length);
    }

    @Test
    void inlineSnapshotRejectsManifestByteCountThatDoesNotMatchEncodedPayload() {
        byte[] encodedPayload = encodedPayload(12);

        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 20L, 30L, "parameters", "scope", "security", 13L),
                payload(), encodedPayload, NOW, 100L))
                .hasMessage("snapshot payload bytes do not match manifest");
    }

    @Test
    void inlineSnapshotRequiresMatchingExecutionIdentityAndOnlyOneSnapshotPerExecution() {
        ReportResultSnapshot snapshot = ReportResultSnapshot.inline(
                900L, succeededExecution(), manifest(encodedPayload(100)), payload(), encodedPayload(100), NOW, 100L);

        assertThat(snapshot.storageType()).isEqualTo(ReportSnapshotStorageType.INLINE);
        assertThat(snapshot.executionId()).isEqualTo(300L);
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                901L, succeededExecution(), manifestFor(301L, 20L, 30L, "parameters", "scope", "security", 100L),
                payload(), encodedPayload(100), NOW, 100L))
                .hasMessage("snapshot execution identity does not match execution");
    }

    @Test
    void inlineSnapshotRejectsAppAndTenantIdentityMismatches() {
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 99L, 30L, "parameters", "scope", "security", 100L),
                payload(), encodedPayload(100), NOW, 100L))
                .hasMessage("snapshot execution identity does not match execution");
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 20L, 99L, "parameters", "scope", "security", 100L),
                payload(), encodedPayload(100), NOW, 100L))
                .hasMessage("snapshot execution identity does not match execution");
    }

    @Test
    void inlineSnapshotRejectsParameterDataScopeAndSecurityDigestMismatches() {
        byte[] encodedPayload = encodedPayload(100);

        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 20L, 30L, "other", "scope", "security", 100L),
                payload(), encodedPayload, NOW, 100L)).hasMessage("snapshot execution identity does not match execution");
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 20L, 30L, "parameters", "other", "security", 100L),
                payload(), encodedPayload, NOW, 100L)).hasMessage("snapshot execution identity does not match execution");
        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, succeededExecution(), manifestFor(300L, 20L, 30L, "parameters", "scope", "other", 100L),
                payload(), encodedPayload, NOW, 100L)).hasMessage("snapshot execution identity does not match execution");
    }

    @Test
    void inlineSnapshotRejectsExecutionThatAlreadyHasASnapshot() {
        ReportExecution executionWithSnapshot = succeededExecution().attachSnapshot(899L);

        assertThatThrownBy(() -> ReportResultSnapshot.inline(
                900L, executionWithSnapshot, manifest(encodedPayload(100)), payload(), encodedPayload(100), NOW, 100L))
                .hasMessage("Report execution already has a snapshot");
    }

    @Test
    void fileBackedSnapshotStoresManifestAndNoInlinePayload() {
        ReportExecution succeeded = succeededExecution();
        ReportSnapshotManifest manifest = manifestWithExternalPayload("sales_lines", "FILE-001", 10_000L);

        ReportResultSnapshot snapshot = ReportResultSnapshot.fileBacked(
                401L, succeeded, manifest, "abc123", Instant.parse("2026-08-22T08:00:00Z"));

        assertThat(snapshot.storageType()).isEqualTo(ReportSnapshotStorageType.FILE_BACKED);
        assertThat(snapshot.payload()).isNull();
        assertThat(snapshot.payloadDigest()).isEqualTo("abc123");
    }

    private static ReportExecution succeededExecution() {
        return ReportExecutionLifecycleTest.queuedExecution().start(700L, NOW).succeed(NOW.plusSeconds(1));
    }

    private static ReportSnapshotManifest manifest(byte[] encodedPayload) {
        return manifestFor(300L, 20L, 30L, "parameters", "scope", "security", encodedPayload.length);
    }

    private static ReportSnapshotManifest manifestFor(Long executionId, Long appId, Long tenantId, String parameterDigest,
                                                      String dataScopeDigest, String securityDigest, long encodedPayloadBytes) {
        return new ReportSnapshotManifest(
                1, executionId, 10L, 100L, appId, tenantId, "definition", "plan", parameterDigest, dataScopeDigest, securityDigest,
                "report-compiler-v1", NOW, ZoneId.of("UTC"), Locale.ROOT, Map.of("sales", "stamp"),
                Map.of("total", List.of("value")), Map.of("lines", 2L), encodedPayloadBytes
        );
    }

    private static ReportSnapshotManifest manifestWithExternalPayload(String slotKey, String fileCode,
                                                                       long encodedPayloadBytes) {
        return new ReportSnapshotManifest(
                1, 300L, 10L, 100L, 20L, 30L, "definition", "plan", "parameters", "scope", "security",
                "report-compiler-v1", NOW, ZoneId.of("UTC"), Locale.ROOT, Map.of("sales", "stamp"),
                Map.of("total", List.of("value")), Map.of("lines", 2L),
                List.of(new ReportSnapshotExternalPayload(slotKey, io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, fileCode, "application/json+gzip", 12L, encodedPayloadBytes, "checksum", 0L)), encodedPayloadBytes
        );
    }

    private static byte[] encodedPayload(int byteCount) {
        return "x".repeat(byteCount).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    private static ReportSnapshotPayload payload() {
        return new ReportSnapshotPayload(Map.of("total", ReportScalar.number("42")), Map.of(), Map.of());
    }
}
