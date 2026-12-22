package io.saasforge.reporting.domain.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportSnapshotExternalPayloadTest {
    @Test
    void externalRowsRequireAnExplicitChunkOffset() {
        assertThatThrownBy(() -> new ReportSnapshotExternalPayload(
                "rows", ReportSnapshotExternalPayloadKind.SLOT, "test-file", "application/json+gzip",
                1L, 10L, "a".repeat(64), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("rowOffset is required");
    }
}
