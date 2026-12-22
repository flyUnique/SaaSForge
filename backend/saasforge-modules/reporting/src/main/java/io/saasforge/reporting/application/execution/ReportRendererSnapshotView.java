package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ReportRendererSnapshotView(
        Long snapshotId,
        Long reportDefinitionId,
        Long reportVersionId,
        ReportPresentation presentation,
        Manifest manifest,
        Map<String, ReportScalar> cellValues,
        Map<String, ReportSlotResult> inlineSlots,
        String locale,
        String zoneId,
        Instant createdAt
) {

    public record Manifest(
            int schemaVersion,
            Long executionId,
            Long reportDefinitionId,
            Long reportVersionId,
            String definitionContentDigest,
            String compiledPlanDigest,
            String compilerVersion,
            Instant executedAt,
            String zoneId,
            String locale,
            Map<String, String> datasetExecutionStamps,
            Map<String, List<String>> slotSchemas,
            Map<String, Long> repeatRegionRowCounts,
            List<ExternalPayload> externalPayloads,
            String securityContextDigest,
            String dataScopeDigest,
            long encodedPayloadBytes
    ) {
    }

    public record ExternalPayload(
            String slotKey,
            String kind,
            String fileCode,
            String contentType,
            long rowCount,
            long byteSize,
            String checksumSha256
    ) {
    }
}
