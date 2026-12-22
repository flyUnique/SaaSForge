package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExecutionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportResultSnapshotEntity;
import io.saasforge.reporting.adapter.persistence.ReportSnapshotPayloadHydrator;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.execution.ReportTriggerType;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportRuntimePersistenceMapper {

    private static final int PARAMETER_BYTES = 64 * 1024;
    private static final int MANIFEST_BYTES = 1024 * 1024;
    private static final int PAYLOAD_BYTES = 5 * 1024 * 1024;

    private final ReportCanonicalJson canonicalJson;

    public ReportRuntimePersistenceMapper(ReportCanonicalJson canonicalJson) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
    }

    public ReportExecutionEntity toEntity(ReportExecution source) {
        Objects.requireNonNull(source, "source");
        ReportExecutionEntity entity = new ReportExecutionEntity();
        entity.setId(source.id());
        entity.setSourceAppId(source.sourceAppId());
        entity.setTenantId(source.tenantId());
        entity.setReportDefinitionId(source.reportDefinitionId());
        entity.setReportVersionId(source.reportVersionId());
        entity.setRouteBindingId(source.routeBindingId());
        entity.setRequestedBy(source.requestedBy());
        entity.setExecutionPrincipalId(source.executionPrincipalId());
        entity.setAsyncJobId(source.asyncJobId());
        entity.setIdempotencyKey(source.idempotencyKey());
        entity.setTriggerType(source.triggerType().name());
        entity.setParameterJson(write(source.parameterEnvelope(), PARAMETER_BYTES, "parameter"));
        entity.setParameterDigest(source.parameterDigest());
        entity.setDataScopeDigest(source.dataScopeDigest());
        entity.setSecurityContextDigest(source.securityDigest());
        entity.setCompiledPlanDigest(source.compiledPlanDigest());
        entity.setStatus(source.status().name());
        entity.setStartedAt(source.startedAt());
        entity.setFinishedAt(source.finishedAt());
        entity.setErrorCode(source.errorCode());
        entity.setErrorMessage(source.errorMessage());
        entity.setCreatedAt(source.submittedAt());
        entity.setUpdatedAt(updatedAt(source));
        entity.setVersionNo(source.versionNo());
        entity.setSnapshotId(source.snapshotId());
        return entity;
    }

    public ReportExecution toExecution(ReportExecutionEntity source) {
        Objects.requireNonNull(source, "source");
        try {
            return new ReportExecution(source.getId(), source.getSourceAppId(), source.getTenantId(),
                    source.getReportDefinitionId(), source.getReportVersionId(), source.getRequestedBy(),
                    source.getExecutionPrincipalId(), source.getAsyncJobId(), source.getIdempotencyKey(),
                    ReportTriggerType.valueOf(source.getTriggerType()), read(source.getParameterJson(), PARAMETER_BYTES,
                    "parameter", ReportParameterEnvelope.class), source.getParameterDigest(), source.getDataScopeDigest(),
                    source.getSecurityContextDigest(), source.getCompiledPlanDigest(), ReportExecutionStatus.valueOf(source.getStatus()),
                    source.getCreatedAt(), source.getStartedAt(), source.getFinishedAt(), source.getErrorCode(),
                    source.getErrorMessage(), source.getSnapshotId(), source.getVersionNo(), source.getRouteBindingId());
        } catch (RuntimeException exception) {
            throw corrupt(exception);
        }
    }

    public ReportResultSnapshotEntity toEntity(ReportResultSnapshot source) {
        Objects.requireNonNull(source, "source");
        ReportResultSnapshotEntity entity = new ReportResultSnapshotEntity();
        entity.setId(source.id());
        entity.setSourceAppId(source.sourceAppId());
        entity.setTenantId(source.tenantId());
        entity.setExecutionId(source.executionId());
        entity.setReportDefinitionId(source.reportDefinitionId());
        entity.setReportVersionId(source.reportVersionId());
        entity.setCompiledPlanDigest(source.manifest().compiledPlanDigest());
        entity.setDataScopeDigest(source.manifest().dataScopeDigest());
        entity.setSecurityContextDigest(source.manifest().securityDigest());
        entity.setManifestJson(write(source.manifest(), MANIFEST_BYTES, "manifest"));
        entity.setResultPayloadJson(source.payload() == null ? null : write(source.payload(), PAYLOAD_BYTES, "result payload"));
        entity.setPayloadDigest(source.payloadDigest());
        entity.setPayloadStorageType(source.storageType().name());
        entity.setCreatedAt(source.createdAt());
        entity.setEncodedPayloadBytes(source.encodedPayloadBytes());
        return entity;
    }

    public ReportResultSnapshot toSnapshot(ReportResultSnapshotEntity source) {
        Objects.requireNonNull(source, "source");
        try {
            ReportSnapshotStorageType storageType = ReportSnapshotStorageType.valueOf(source.getPayloadStorageType());
            ReportSnapshotManifest manifest = hydrateManifest(read(source.getManifestJson(), MANIFEST_BYTES,
                    "manifest", ReportSnapshotManifest.class));
            requireMatchingIdentity(source, manifest);
            if (storageType == ReportSnapshotStorageType.FILE_BACKED) {
                return ReportResultSnapshot.restore(source.getId(), manifest, null,
                        source.getPayloadDigest(), source.getCreatedAt());
            }
            ReportSnapshotPayload payload = source.getResultPayloadJson() == null ? null
                    : read(source.getResultPayloadJson(), PAYLOAD_BYTES, "result payload", ReportSnapshotPayload.class);
            if (payload != null) {
                payload = ReportSnapshotPayloadHydrator.hydrate(canonicalJson, payload);
            }
            if (storageType != ReportSnapshotStorageType.INLINE || payload == null) {
                throw new IllegalArgumentException("unsupported snapshot storage payload");
            }
            return ReportResultSnapshot.restore(source.getId(), manifest, payload,
                    source.getPayloadDigest(), source.getCreatedAt());
        } catch (RuntimeException exception) {
            throw corrupt(exception);
        }
    }

    private ReportSnapshotManifest hydrateManifest(ReportSnapshotManifest manifest) {
        ReportSnapshotPayload payload = ReportSnapshotPayloadHydrator.hydrate(canonicalJson, manifest.manifestPayload());
        return new ReportSnapshotManifest(manifest.schemaVersion(), manifest.executionId(),
                manifest.reportDefinitionId(), manifest.reportVersionId(), manifest.sourceAppId(), manifest.tenantId(),
                manifest.definitionContentDigest(), manifest.compiledPlanDigest(), manifest.parameterDigest(),
                manifest.dataScopeDigest(), manifest.securityDigest(), manifest.compilerVersion(), manifest.executedAt(),
                manifest.zoneId(), manifest.locale(), manifest.datasetExecutionStamps(), manifest.slotSchemas(),
                manifest.repeatRegionRowCounts(), manifest.externalPayloads(), payload, manifest.encodedPayloadBytes());
    }

    private static void requireMatchingIdentity(ReportResultSnapshotEntity source, ReportSnapshotManifest manifest) {
        if (!source.getExecutionId().equals(manifest.executionId())
                || !source.getReportDefinitionId().equals(manifest.reportDefinitionId())
                || !source.getReportVersionId().equals(manifest.reportVersionId())
                || !source.getSourceAppId().equals(manifest.sourceAppId())
                || !source.getTenantId().equals(manifest.tenantId())
                || !source.getCompiledPlanDigest().equals(manifest.compiledPlanDigest())
                || !source.getDataScopeDigest().equals(manifest.dataScopeDigest())
                || !source.getSecurityContextDigest().equals(manifest.securityDigest())) {
            throw new IllegalArgumentException("snapshot identity does not match manifest");
        }
    }

    private String write(Object value, int limit, String field) {
        String json = canonicalJson.write(value);
        assertLimit(json, limit, field);
        return json;
    }

    private <T> T read(String value, int limit, String field, Class<T> type) {
        if (value == null) throw new IllegalArgumentException(field + " is required");
        assertLimit(value, limit, field);
        return canonicalJson.read(canonicalJson.readTree(value), type);
    }

    private static java.time.Instant updatedAt(ReportExecution source) {
        if (source.finishedAt() != null) return source.finishedAt();
        if (source.startedAt() != null) return source.startedAt();
        return source.submittedAt();
    }

    private static void assertLimit(String value, int limit, String field) {
        if (value.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new IllegalArgumentException(field + " exceeds " + limit + " bytes");
        }
    }

    private static ReportingRuntimeException corrupt(Throwable cause) {
        return new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                ReportingErrorCode.SNAPSHOT_CORRUPT.externalCode(), cause);
    }
}
