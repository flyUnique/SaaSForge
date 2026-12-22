package io.saasforge.app.dataexchange.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.CodeVersionAudit;
import io.saasforge.security.PrincipalType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.file.application.FileAccessUrlResult;
import io.saasforge.dataexchange.application.query.QueryPreviewResult;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public final class DataExchangeWebMapper {

    static final String EMPTY_JSON_OBJECT = "{}";
    static final String EMPTY_JSON_ARRAY = "[]";

    private DataExchangeWebMapper() {
    }

    static QueryPreviewResult preview(QueryPreviewResult result) {
        var rows = result.rows().stream().<Map<String, Object>>map(row -> {
            Map<String, Object> values = new LinkedHashMap<>();
            row.forEach((name, value) -> values.put(name, value instanceof BigInteger integer
                    ? integer.toString() : value instanceof BigDecimal decimal ? decimal.toPlainString() : value));
            return values;
        }).toList();
        return new QueryPreviewResult(result.columns(), rows);
    }

    static DataSourceView from(ExchangeDataSource dataSource) {
        return from(dataSource, null);
    }

    static DataSourceView from(ExchangeDataSource dataSource, VersionView pendingReviewVersion) {
        return new DataSourceView(
                id(dataSource.dataSourceId()),
                dataSource.dataSourceCode(),
                dataSource.scope(),
                id(dataSource.tenantId()),
                id(dataSource.currentPublishedVersionId()),
                pendingReviewVersion == null ? null : id(pendingReviewVersion.versionId()),
                pendingReviewVersion == null ? null : pendingReviewVersion.status(),
                dataSource.enabled(),
                dataSource.createdAt(),
                dataSource.updatedAt()
        );
    }

    static ExchangeQueryView from(ExchangeQuery query) {
        return new ExchangeQueryView(
                id(query.queryId()),
                query.queryCode(),
                query.scope(),
                id(query.tenantId()),
                id(query.currentPublishedVersionId()),
                query.enabled(),
                query.createdAt(),
                query.updatedAt()
        );
    }

    static ExchangeTemplateView from(ExchangeTemplate template) {
        return new ExchangeTemplateView(
                id(template.templateId()),
                template.templateCode(),
                template.direction(),
                template.scope(),
                id(template.tenantId()),
                id(template.currentPublishedVersionId()),
                template.enabled(),
                template.createdAt(),
                template.updatedAt()
        );
    }

    static DataSourceVersionView dataSourceVersion(VersionView version) {
        return new DataSourceVersionView(
                version.resourceType().name(),
                id(version.resourceId()),
                id(version.versionId()),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest(),
                version.credentialsConfigured()
        );
    }

    static DataSourceVersionDetailView dataSourceVersionDetail(
            ObjectMapper objectMapper,
            ExchangeDataSourceVersion version,
            boolean credentialsConfigured
    ) {
        return new DataSourceVersionDetailView(
                "DATA_SOURCE",
                id(version.dataSourceId()),
                id(version.versionId()),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest(),
                credentialsConfigured,
                version.databaseType(),
                version.credentialMode(),
                version.configRef(),
                jsonNode(objectMapper, version.connectionConfigJson(), EMPTY_JSON_OBJECT),
                jsonNode(objectMapper, version.resourcePolicyJson(), EMPTY_JSON_OBJECT),
                version.tenantIsolationMode(),
                codeAudit(version.audit().codeAudit())
        );
    }

    static ExchangeQueryVersionView queryVersion(VersionView version) {
        return new ExchangeQueryVersionView(
                version.resourceType().name(),
                id(version.resourceId()),
                id(version.versionId()),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    static ExchangeQueryVersionDetailView queryVersionDetail(
            ObjectMapper objectMapper,
            ExchangeQueryVersion version
    ) {
        return new ExchangeQueryVersionDetailView(
                "QUERY",
                id(version.queryId()),
                id(version.versionId()),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest(),
                version.sql(),
                version.dataScope(),
                id(version.dataSourceId()),
                id(version.dataSourceVersionId()),
                jsonNode(objectMapper, version.parameterSchemaJson(), EMPTY_JSON_OBJECT),
                jsonNode(objectMapper, version.outputSchemaJson(), EMPTY_JSON_ARRAY),
                version.maxRows(),
                version.queryTimeoutSeconds(),
                version.securityScopeContract() == null ? null : jsonNode(
                        objectMapper, version.securityScopeContract().canonicalJson(), EMPTY_JSON_OBJECT),
                codeAudit(version.audit().codeAudit())
        );
    }

    static ExchangeTemplateVersionView templateVersion(VersionView version) {
        return new ExchangeTemplateVersionView(
                version.resourceType().name(),
                id(version.resourceId()),
                id(version.versionId()),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    static TemplateDownloadView templateDownload(Long versionId, FileAccessUrlResult file) {
        return new TemplateDownloadView(id(versionId), file);
    }

    static String json(ObjectMapper objectMapper, JsonNode node, String defaultJson) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return defaultJson;
        }
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("invalid json configuration", exception);
        }
    }

    static JsonNode jsonNode(ObjectMapper objectMapper, String json, String defaultJson) {
        try {
            return objectMapper.readTree(json == null || json.isBlank() ? defaultJson : json);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("invalid json configuration", exception);
        }
    }

    static String id(Long value) {
        return value == null ? null : value.toString();
    }

    public record DataSourceView(
            String id,
            String dataSourceCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
            String tenantId,
            String currentPublishedVersionId,
            String pendingReviewVersionId,
            ExchangeVersionStatus pendingReviewStatus,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ExchangeQueryView(
            String id,
            String queryCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
            String tenantId,
            String currentPublishedVersionId,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ExchangeTemplateView(
            String id,
            String templateCode,
            ExchangeDirection direction,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
            String tenantId,
            String currentPublishedVersionId,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record DataSourceVersionView(
            String resourceType,
            String resourceId,
            String versionId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeVersionStatus status,
            String contentDigest,
            boolean credentialsConfigured
    ) {
    }

    public record DataSourceVersionDetailView(
            String resourceType,
            String resourceId,
            String versionId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeVersionStatus status,
            String contentDigest,
            boolean credentialsConfigured,
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            JsonNode connectionConfig,
            JsonNode resourcePolicy,
            TenantIsolationMode tenantIsolationMode,
            CodeVersionAuditView codeAudit
    ) {
    }

    public record ExchangeQueryVersionView(
            String resourceType,
            String resourceId,
            String versionId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeVersionStatus status,
            String contentDigest
    ) {
    }

    public record ExchangeQueryVersionDetailView(
            String resourceType,
            String resourceId,
            String versionId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeVersionStatus status,
            String contentDigest,
            String sql,
            QueryDataScope dataScope,
            String dataSourceId,
            String dataSourceVersionId,
            JsonNode parameterSchema,
            JsonNode outputSchema,
            int maxRows,
            int queryTimeoutSeconds,
            JsonNode securityScopeContract,
            CodeVersionAuditView codeAudit
    ) {
    }

    public record ExchangeTemplateVersionView(
            String resourceType,
            String resourceId,
            String versionId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeVersionStatus status,
            String contentDigest
    ) {
    }

    public record TemplateValidationView(
            String versionId,
            boolean valid,
            String validationStatus,
            String templateFileCode,
            String contentDigest
    ) {
    }

    static TemplateVersionDetailView templateVersionDetail(ObjectMapper objectMapper, ExchangeTemplateVersion version) {
        return new TemplateVersionDetailView(id(version.versionId()), id(version.templateId()), version.versionNo(),
                version.source(), version.status(), version.contentDigest(), version.processingMode(), version.templateFileCode(),
                id(version.queryVersionId()), version.importHandlerCode(), version.importCommitMode(), version.importExecutionMode(),
                jsonNode(objectMapper, version.definitionJson(), EMPTY_JSON_OBJECT), version.maxRows(), version.timeoutSeconds(), codeAudit(version.audit().codeAudit()));
    }

    public record TemplateVersionDetailView(String versionId, String resourceId, int versionNo,
            ExchangeConfigSource source, ExchangeVersionStatus status, String contentDigest,
            io.saasforge.dataexchange.domain.template.ExchangeProcessingMode processingMode, String templateFileCode,
            String queryVersionId, String importHandlerCode,
            io.saasforge.dataexchange.domain.template.ImportCommitMode importCommitMode,
            io.saasforge.dataexchange.domain.template.ImportExecutionMode importExecutionMode,
            JsonNode definition, int maxRows, int timeoutSeconds, CodeVersionAuditView codeAudit) {
    }

    public record TemplateDownloadView(
            String versionId,
            FileAccessUrlResult file
    ) {
    }

    static CodeVersionAuditView codeAudit(CodeVersionAudit facts) {
        return facts == null ? null : new CodeVersionAuditView(codeAction(facts.registration()),
                codeAction(facts.publication()), codeAction(facts.retirement()));
    }

    private static CodeVersionActionView codeAction(CodeVersionAudit.Action action) {
        return action == null ? null : new CodeVersionActionView(action.execution().actorType(),
                id(action.execution().actorId()), action.execution().executionRef(), action.occurredAt());
    }

    public record CodeVersionAuditView(CodeVersionActionView registration, CodeVersionActionView publication,
                                       CodeVersionActionView retirement) { }

    public record CodeVersionActionView(PrincipalType actorType, String actorId, String executionRef, Instant occurredAt) { }

}
