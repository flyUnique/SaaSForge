package io.saasforge.reporting.domain.execution;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public record ReportSnapshotManifest(int schemaVersion, Long executionId, Long reportDefinitionId, Long reportVersionId,
                                     Long sourceAppId, Long tenantId, String definitionContentDigest,
                                     String compiledPlanDigest, String parameterDigest, String dataScopeDigest,
                                     String securityDigest, String compilerVersion, Instant executedAt, ZoneId zoneId,
                                     Locale locale, Map<String, String> datasetExecutionStamps,
                                     Map<String, List<String>> slotSchemas, Map<String, Long> repeatRegionRowCounts,
                                     List<ReportSnapshotExternalPayload> externalPayloads,
                                     ReportSnapshotPayload manifestPayload, long encodedPayloadBytes) {

    public ReportSnapshotManifest {
        if (schemaVersion != 1) throw new IllegalArgumentException("schemaVersion must be 1");
        requireId(executionId, "executionId");
        requireId(reportDefinitionId, "reportDefinitionId");
        requireId(reportVersionId, "reportVersionId");
        requireId(sourceAppId, "sourceAppId");
        requireId(tenantId, "tenantId");
        requireValue(definitionContentDigest, "definitionContentDigest");
        requireValue(compiledPlanDigest, "compiledPlanDigest");
        requireValue(parameterDigest, "parameterDigest");
        requireValue(dataScopeDigest, "dataScopeDigest");
        requireValue(securityDigest, "securityDigest");
        requireValue(compilerVersion, "compilerVersion");
        Objects.requireNonNull(executedAt, "executedAt");
        Objects.requireNonNull(zoneId, "zoneId");
        Objects.requireNonNull(locale, "locale");
        datasetExecutionStamps = immutableMap(datasetExecutionStamps, "datasetExecutionStamps");
        slotSchemas = immutableSchemas(slotSchemas);
        repeatRegionRowCounts = immutableMap(repeatRegionRowCounts, "repeatRegionRowCounts");
        externalPayloads = List.copyOf(Objects.requireNonNull(externalPayloads, "externalPayloads"));
        manifestPayload = Objects.requireNonNull(manifestPayload, "manifestPayload");
        if (encodedPayloadBytes < 0) throw new IllegalArgumentException("encodedPayloadBytes must not be negative");
    }

    public ReportSnapshotManifest(int schemaVersion, Long executionId, Long reportDefinitionId, Long reportVersionId,
                                  Long sourceAppId, Long tenantId, String definitionContentDigest,
                                  String compiledPlanDigest, String parameterDigest, String dataScopeDigest,
                                  String securityDigest, String compilerVersion, Instant executedAt, ZoneId zoneId,
                                  Locale locale, Map<String, String> datasetExecutionStamps,
                                  Map<String, List<String>> slotSchemas, Map<String, Long> repeatRegionRowCounts,
                                  long encodedPayloadBytes) {
        this(schemaVersion, executionId, reportDefinitionId, reportVersionId, sourceAppId, tenantId,
                definitionContentDigest, compiledPlanDigest, parameterDigest, dataScopeDigest, securityDigest,
                compilerVersion, executedAt, zoneId, locale, datasetExecutionStamps, slotSchemas,
                repeatRegionRowCounts, List.of(), emptyPayload(), encodedPayloadBytes);
    }

    public ReportSnapshotManifest(int schemaVersion, Long executionId, Long reportDefinitionId, Long reportVersionId,
                                  Long sourceAppId, Long tenantId, String definitionContentDigest,
                                  String compiledPlanDigest, String parameterDigest, String dataScopeDigest,
                                  String securityDigest, String compilerVersion, Instant executedAt, ZoneId zoneId,
                                  Locale locale, Map<String, String> datasetExecutionStamps,
                                  Map<String, List<String>> slotSchemas, Map<String, Long> repeatRegionRowCounts,
                                  List<ReportSnapshotExternalPayload> externalPayloads, long encodedPayloadBytes) {
        this(schemaVersion, executionId, reportDefinitionId, reportVersionId, sourceAppId, tenantId,
                definitionContentDigest, compiledPlanDigest, parameterDigest, dataScopeDigest, securityDigest,
                compilerVersion, executedAt, zoneId, locale, datasetExecutionStamps, slotSchemas,
                repeatRegionRowCounts, externalPayloads, emptyPayload(), encodedPayloadBytes);
    }

    private static ReportSnapshotPayload emptyPayload() {
        return new ReportSnapshotPayload(Map.of(), Map.of(), Map.of());
    }

    private static Map<String, List<String>> immutableSchemas(Map<String, List<String>> schemas) {
        Objects.requireNonNull(schemas, "slotSchemas");
        Map<String, List<String>> copy = new LinkedHashMap<>();
        schemas.forEach((key, value) -> copy.put(key, List.copyOf(Objects.requireNonNull(value, "slot schema"))));
        return Collections.unmodifiableMap(copy);
    }

    private static <T> Map<String, T> immutableMap(Map<String, T> values, String name) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, name)));
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireValue(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
