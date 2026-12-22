package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceJsonPolicy;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;

import java.util.Objects;
import java.util.Set;

/** Authored content only; target credentials, connection details, files and native IDs are bound independently. */
public final class ExchangePortableContent {
    private ExchangePortableContent() { }

    public record Parent(String resourceCode, boolean enabled) {
        public Parent { text(resourceCode, "resourceCode"); }
    }

    public record Reference(String resourceType, String scope, String tenantCode, String resourceCode, int revisionNo) {
        public Reference {
            if (!Set.of("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION").contains(resourceType))
                throw new IllegalArgumentException("EXCHANGE_PORTABLE_DEPENDENCY_TYPE_INVALID");
            if (!Set.of("APP", "TENANT").contains(scope)
                    || scope.equals("APP") && tenantCode != null || scope.equals("TENANT") && tenantCode == null)
                throw new IllegalArgumentException("EXCHANGE_PORTABLE_DEPENDENCY_OWNER_INVALID");
            if (tenantCode != null) text(tenantCode, "tenantCode");
            text(resourceCode, "resourceCode");
            positive(revisionNo, "revisionNo");
        }
    }

    public record DataSource(Parent parent, int sourceRevision, ExchangeConfigSource source, String databaseType,
                             TenantIsolationMode tenantIsolationMode, String resourcePolicyJson) {
        public DataSource {
            identity(parent, sourceRevision, source);
            text(databaseType, "databaseType");
            Objects.requireNonNull(tenantIsolationMode, "tenantIsolationMode");
            resourcePolicyJson = ExchangeJsonCanonicalizer.canonicalObject(resourcePolicyJson, "resourcePolicyJson");
            ExchangeDataSourceJsonPolicy.validateResourcePolicy(resourcePolicyJson,
                    io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType.require(databaseType));
        }
    }

    public record Query(Parent parent, int sourceRevision, ExchangeConfigSource source, String sql, QueryDataScope dataScope,
                        String parameterSchemaJson, String outputSchemaJson, QuerySecurityScopeContract securityContract,
                        Reference dataSource, int maxRows, int timeoutSeconds) {
        public Query {
            identity(parent, sourceRevision, source);
            if (sql == null || sql.isBlank()) throw new IllegalArgumentException("sql is required");
            Objects.requireNonNull(dataScope, "dataScope");
            if (dataScope == QueryDataScope.TENANT && securityContract == null
                    || dataScope == QueryDataScope.PLATFORM && securityContract != null)
                throw new IllegalArgumentException("EXCHANGE_PORTABLE_SECURITY_CONTRACT_INVALID");
            parameterSchemaJson = ExchangeJsonCanonicalizer.canonicalObject(parameterSchemaJson, "parameterSchemaJson");
            outputSchemaJson = ExchangeJsonCanonicalizer.canonicalObjectOrArray(outputSchemaJson, "outputSchemaJson");
            dependency(dataSource, "EXCHANGE_DATA_SOURCE");
            budgets(maxRows, timeoutSeconds);
        }
    }

    public record Template(Parent parent, int sourceRevision, ExchangeDirection direction, ExchangeConfigSource source,
                           ExchangeProcessingMode processingMode, String attachmentLogicalKey, Reference query,
                           String importHandlerCode, ImportCommitMode importCommitMode, ImportExecutionMode importExecutionMode,
                           String definitionJson, int maxRows, int timeoutSeconds) {
        public Template {
            identity(parent, sourceRevision, source);
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(processingMode, "processingMode");
            if (attachmentLogicalKey != null) text(attachmentLogicalKey, "attachmentLogicalKey");
            if (query != null) dependency(query, "EXCHANGE_QUERY_VERSION");
            if (importHandlerCode != null) text(importHandlerCode, "importHandlerCode");
            definitionJson = ExchangeJsonCanonicalizer.canonicalObject(definitionJson, "definitionJson");
            budgets(maxRows, timeoutSeconds);
        }
    }

    public static DataSource dataSource(ExchangeDataSource parent, ExchangeDataSourceVersion version) {
        sameResource(parent.dataSourceId(), version.dataSourceId());
        return new DataSource(new Parent(parent.dataSourceCode(), parent.enabled()), version.versionNo(), version.source(),
                version.databaseType(), version.tenantIsolationMode(), version.resourcePolicyJson());
    }

    public static Query query(ExchangeQuery parent, ExchangeQueryVersion version, Reference dataSource) {
        sameResource(parent.queryId(), version.queryId());
        return new Query(new Parent(parent.queryCode(), parent.enabled()), version.versionNo(), version.source(), version.sql(),
                version.dataScope(), version.parameterSchemaJson(), version.outputSchemaJson(), version.securityScopeContract(),
                dataSource, version.maxRows(), version.queryTimeoutSeconds());
    }

    public static Template template(ExchangeTemplate parent, ExchangeTemplateVersion version, String attachmentLogicalKey,
                                    Reference query) {
        sameResource(parent.templateId(), version.templateId());
        if ((version.templateFileCode() == null) != (attachmentLogicalKey == null)
                || (version.queryVersionId() == null) != (query == null))
            throw new IllegalArgumentException("EXCHANGE_PORTABLE_DEPENDENCY_MISSING");
        return new Template(new Parent(parent.templateCode(), parent.enabled()), version.versionNo(), parent.direction(),
                version.source(), version.processingMode(), attachmentLogicalKey, query, version.importHandlerCode(),
                version.importCommitMode(), version.importExecutionMode(), version.definitionJson(), version.maxRows(),
                version.timeoutSeconds());
    }

    private static void sameResource(Long expected, Long actual) {
        if (!Objects.equals(expected, actual)) throw new IllegalArgumentException("EXCHANGE_PORTABLE_RESOURCE_MISMATCH");
    }

    private static void dependency(Reference reference, String type) {
        if (reference == null || !type.equals(reference.resourceType()))
            throw new IllegalArgumentException("EXCHANGE_PORTABLE_DEPENDENCY_TYPE_INVALID");
    }

    private static void identity(Parent parent, int revision, ExchangeConfigSource source) {
        Objects.requireNonNull(parent, "parent");
        positive(revision, "sourceRevision");
        Objects.requireNonNull(source, "source");
    }

    private static void budgets(int maxRows, int timeoutSeconds) {
        positive(maxRows, "maxRows");
        positive(timeoutSeconds, "timeoutSeconds");
    }

    private static void positive(int value, String field) {
        if (value <= 0) throw new IllegalArgumentException(field + " must be positive");
    }

    private static void text(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > 160)
            throw new IllegalArgumentException(field + " must be bounded non-blank text");
    }
}
