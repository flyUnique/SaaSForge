package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent;

import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportDefinitionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionDependencyEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDependencySnapshotIdentity;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportValidationResult;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionAudit;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class ReportDefinitionPersistenceMapper {

    private static final int DEFINITION_BYTES = 1024 * 1024;
    private static final int COMPILED_PLAN_BYTES = 5 * 1024 * 1024;
    private static final int VALIDATION_BYTES = 64 * 1024;

    private final ReportCanonicalJson canonicalJson;

    public String writeParentContent(ParentContent parent) {
        return canonicalJson.write(parent);
    }

    public ParentContent readParentContent(String value) {
        var tree = canonicalJson.readTree(value);
        if (!tree.isObject() || tree.size() != 4 || !tree.path("code").isTextual() || !tree.path("name").isTextual()
                || !tree.path("enabled").isBoolean() || !(tree.path("description").isTextual() || tree.path("description").isNull())) {
            throw new IllegalArgumentException("REPORT_RELEASE_PARENT_INVALID");
        }
        return new ParentContent(tree.get("code").textValue(), tree.get("name").textValue(),
                tree.get("description").textValue(), tree.get("enabled").booleanValue());
    }

    public ReportDefinitionPersistenceMapper(ReportCanonicalJson canonicalJson) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
    }

    public ReportDefinitionEntity toEntity(ReportDefinition source) {
        Objects.requireNonNull(source, "source");
        ReportDefinitionEntity entity = new ReportDefinitionEntity();
        entity.setId(source.id());
        entity.setAppId(source.appId());
        entity.setCode(source.code());
        entity.setName(source.name());
        entity.setDescription(source.description());
        entity.setEnabled(source.enabled());
        entity.setCurrentDraftVersionId(source.currentDraftVersionId());
        entity.setCurrentPublishedVersionId(source.currentPublishedVersionId());
        entity.setCreatedBy(source.createdBy());
        entity.setUpdatedBy(source.updatedBy());
        entity.setVersionNo(source.versionNo());
        entity.setCreatedAt(source.createdAt());
        entity.setUpdatedAt(source.updatedAt());
        entity.setArchivedAt(source.archivedAt());
        return entity;
    }

    public ReportDefinition toDomain(ReportDefinitionEntity source) {
        Objects.requireNonNull(source, "source");
        return new ReportDefinition(source.getId(), source.getAppId(), source.getCode(), source.getName(),
                source.getDescription(), source.isEnabled(), source.getCurrentDraftVersionId(),
                source.getCurrentPublishedVersionId(), source.getCreatedBy(), source.getUpdatedBy(), source.getVersionNo(),
                source.getCreatedAt(), source.getUpdatedAt(), source.getArchivedAt());
    }

    public ReportVersionEntity toEntity(ReportVersion source) {
        Objects.requireNonNull(source, "source");
        ReportVersionEntity entity = new ReportVersionEntity();
        entity.setId(source.id());
        entity.setAppId(source.appId());
        entity.setReportDefinitionId(source.reportDefinitionId());
        entity.setRevisionNo(source.revisionNo());
        entity.setStatus(source.status().name());
        entity.setSchemaVersion(source.payload().schemaVersion());
        entity.setDefinitionJson(write(source.payload(), DEFINITION_BYTES, "definition"));
        entity.setDefinitionContentDigest(source.currentDefinitionContentDigest());
        entity.setRendererKey(source.payload().presentation().rendererKey());
        entity.setRendererContractVersion(source.payload().presentation().rendererContractVersion());
        if (source.validation() != null) {
            entity.setCompiledPlanJson(source.validation().compiledPlan() == null ? null
                    : write(source.validation().compiledPlan(), COMPILED_PLAN_BYTES, "compiled plan"));
            entity.setCompiledPlanDigest(source.validation().compiledPlanDigest());
            entity.setValidationJson(write(
                    new ValidationPayload(source.validation()), VALIDATION_BYTES, "validation"));
        }
        entity.setInstalledDigest(source.installedDigest());
        ReportVersionAudit audit = source.audit();
        entity.setCreatedBy(audit.createdBy());
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedBy(audit.updatedBy());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setPublishedBy(audit.publishedBy());
        entity.setPublishedAt(audit.publishedAt());
        entity.setArchivedBy(audit.archivedBy());
        entity.setSealedBy(audit.sealedBy());
        entity.setArchivedAt(audit.archivedAt());
        entity.setSealedAt(audit.sealedAt());
        entity.setVersionNo(source.versionNo());
        return entity;
    }

    public ReportVersion toDomain(ReportVersionEntity source) {
        Objects.requireNonNull(source, "source");
        try {
            if (source.getSchemaVersion() != 1) {
                throw new ReportingRuntimeException(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED,
                        ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED.externalCode());
            }
            String definitionJson = read(source.getDefinitionJson(), DEFINITION_BYTES, "definition");
            var payload = canonicalJson.readDefinition(canonicalJson.readTree(definitionJson));
            if (payload.schemaVersion() != source.getSchemaVersion()) {
                throw new ReportingRuntimeException(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED,
                        ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED.externalCode());
            }
            CompiledReportPlan plan = source.getCompiledPlanJson() == null ? null
                    : canonicalJson.readCompiledPlan(canonicalJson.readTree(read(source.getCompiledPlanJson(),
                            COMPILED_PLAN_BYTES, "compiled plan")));
            ReportValidationResult validation = source.getValidationJson() == null ? null
                    : validation(read(source.getValidationJson(), VALIDATION_BYTES, "validation"), plan);
            return new ReportVersion(source.getId(), source.getAppId(), source.getReportDefinitionId(), source.getRevisionNo(),
                    ReportVersionStatus.valueOf(source.getStatus()), payload, source.getDefinitionContentDigest(), validation,
                    new ReportVersionAudit(source.getCreatedBy(), source.getCreatedAt(), source.getUpdatedBy(), source.getUpdatedAt(),
                            source.getPublishedBy(), source.getPublishedAt(), source.getArchivedBy(), source.getArchivedAt(),
                            source.getSealedBy(), source.getSealedAt()),
                    source.getVersionNo(), source.getInstalledDigest());
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            if (isSchemaVersionFailure(exception)) {
                throw new ReportingRuntimeException(ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED,
                        ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED.externalCode(), exception);
            }
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                    ReportingErrorCode.SNAPSHOT_CORRUPT.externalCode(), exception);
        }
    }

    public List<ReportVersionDependencyEntity> toDependencyEntities(
            ReportVersion version, List<ReportDependency> dependencies, Instant createdAt
    ) {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(createdAt, "createdAt");
        return ReportDependencySnapshotIdentity.persistedIdentities(dependencies).stream()
                .map(dependency -> toDependencyEntity(version, dependency, createdAt))
                .toList();
    }

    public ReportDependency toDomain(ReportVersionDependencyEntity source) {
        try {
            ReportDependencyType type = ReportDependencyType.valueOf(source.getDependencyType());
            if (type == ReportDependencyType.BI_DATASET_VERSION || type == ReportDependencyType.BI_METRIC_VERSION) {
                return new ReportDependency(type, String.valueOf(source.getDependencyResourceId()), source.getDependencyResourceId(),
                        String.valueOf(source.getDependencyVersionId()), source.getDependencyDigest());
            }
            return new ReportDependency(type, source.getDependencyKey(), null, source.getDependencyContractVersion(),
                    source.getDependencyDigest());
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                    ReportingErrorCode.SNAPSHOT_CORRUPT.externalCode(), exception);
        }
    }

    private ReportVersionDependencyEntity toDependencyEntity(ReportVersion version, ReportDependency dependency, Instant createdAt) {
        ReportVersionDependencyEntity entity = new ReportVersionDependencyEntity();
        entity.setAppId(version.appId());
        entity.setReportVersionId(version.id());
        entity.setDependencyType(dependency.dependencyType().name());
        if (dependency.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                || dependency.dependencyType() == ReportDependencyType.BI_METRIC_VERSION) {
            entity.setDependencyResourceId(Objects.requireNonNull(dependency.resourceId(), "resourceId"));
            entity.setDependencyVersionId(parseDependencyVersion(dependency.version()));
        } else {
            entity.setDependencyKey(dependency.resourceKey());
            entity.setDependencyContractVersion(dependency.version());
        }
        entity.setDependencyDigest(dependency.contentDigest());
        entity.setCreatedAt(createdAt);
        return entity;
    }

    private ReportValidationResult validation(String value, CompiledReportPlan plan) {
        JsonNode node = canonicalJson.readTree(value);
        List<ReportDependency> dependencies = values(node.path("dependencies")).stream()
                .map(this::dependency).sorted().toList();
        List<ReportValidationIssue> issues = values(node.path("issues")).stream().map(this::issue).sorted().toList();
        return new ReportValidationResult(requiredText(node, "definitionContentDigest"), plan,
                nullableText(node, "compiledPlanDigest"), dependencies, issues,
                Instant.parse(requiredText(node, "validatedAt")));
    }

    private ReportDependency dependency(JsonNode node) {
        ReportDependencyType type = ReportDependencyType.valueOf(requiredText(node, "dependencyType"));
        return new ReportDependency(type, requiredText(node, "resourceKey"),
                node.hasNonNull("resourceId") ? node.get("resourceId").longValue() : null,
                requiredText(node, "version"), requiredText(node, "contentDigest"));
    }

    private ReportValidationIssue issue(JsonNode node) {
        List<String> path = values(node.path("logicalPath")).stream().map(JsonNode::textValue).toList();
        return new ReportValidationIssue(requiredText(node, "code"), requiredText(node, "message"),
                nullableText(node, "location"), path);
    }

    private String write(Object value, int limit, String field) {
        String json = canonicalJson.write(value);
        assertLimit(json, limit, field);
        return json;
    }

    private String read(String value, int limit, String field) {
        if (value == null) throw new IllegalArgumentException(field + " is required");
        assertLimit(value, limit, field);
        return value;
    }

    private static void assertLimit(String value, int limit, String field) {
        if (value.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new IllegalArgumentException(field + " exceeds " + limit + " bytes");
        }
    }

    private static Long parseDependencyVersion(String value) {
        try { return Long.valueOf(value); }
        catch (NumberFormatException exception) { throw new IllegalArgumentException("BI dependency version must be an ID", exception); }
    }

    private static String requiredText(JsonNode node, String field) {
        String value = nullableText(node, field);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value;
    }

    private static String nullableText(JsonNode node, String field) {
        return node.hasNonNull(field) && node.get(field).isTextual() ? node.get(field).textValue() : null;
    }

    private static List<JsonNode> values(JsonNode node) {
        if (!node.isArray()) return List.of();
        java.util.ArrayList<JsonNode> values = new java.util.ArrayList<>();
        node.forEach(values::add);
        return values;
    }

    private static boolean isSchemaVersionFailure(RuntimeException exception) {
        String message = exception.getMessage();
        return message != null && (message.contains("schemaVersion") || message.contains("unsupported plan version"));
    }

    private record ValidationPayload(
            String definitionContentDigest, String compiledPlanDigest, List<ReportDependency> dependencies,
            List<ReportValidationIssue> issues, Instant validatedAt
    ) {
        private ValidationPayload(ReportValidationResult value) {
            this(value.definitionContentDigest(), value.compiledPlanDigest(), value.dependencies(), value.issues(), value.validatedAt());
        }
    }
}
