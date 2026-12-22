package io.saasforge.dataexchange.application.query;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class ExchangeQueryPreviewService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeQueryPreviewService.class);
    private static final String TENANT_PARAMETER = "__tenantId";
    private static final Object MASKED_VALUE = "****";

    private final ExchangeQueryRepository queries;
    private final ExchangeDataSourceRepository dataSources;
    private final SqlSafetyValidator safetyValidator;
    private final SqlQueryExecutor queryExecutor;
    private final DataExchangeProperties properties;
    private final ObjectMapper objectMapper;
    private final DataScopeGuardProfileRegistry dataScopeProfiles;
    private final Supplier<QueryVersionBindingService> versionBindings;




    public ExchangeQueryPreviewService(ExchangeQueryRepository queries, ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator, SqlQueryExecutor queryExecutor, DataExchangeProperties properties,
            ObjectMapper objectMapper, DataScopeGuardProfileRegistry dataScopeProfiles,
            Supplier<QueryVersionBindingService> versionBindings) {
        this.versionBindings = Objects.requireNonNull(versionBindings);
        this.queries = Objects.requireNonNull(queries, "queries");
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.safetyValidator = Objects.requireNonNull(safetyValidator, "safetyValidator");
        this.queryExecutor = Objects.requireNonNull(queryExecutor, "queryExecutor");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.dataScopeProfiles = Objects.requireNonNull(dataScopeProfiles, "dataScopeProfiles");
    }

    @Transactional(readOnly = true)
    public SqlValidationResult validate(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.QUERY_PREVIEW);
        ExchangeQueryVersion queryVersion = requireQueryVersion(context, versionId);
        requirePlatformDataScopePermission(context, queryVersion.dataScope());
        ExchangeDataSourceVersion dataSourceVersion = requireDataSourceVersion(context, queryVersion);
        CanonicalDataScopeSet dataScopes = resolveDataScopes(context, queryVersion);
        SqlValidationResult result = safetyValidator.validate(
                validationRequest(queryVersion, dataSourceVersion, dataScopes)
        );
        log.info("exchangeQueryPreviewValidated tenantId={} queryId={} queryVersionId={} dataSourceId={} dataSourceVersionId={} valid={}",
                context.tenantId(), queryVersion.queryId(), queryVersion.versionId(), dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionId(), result.valid());
        return result;
    }

    public QueryPreviewResult preview(
            SecurityContext context,
            Long versionId,
            Map<String, Object> parameters
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_PREVIEW);
        ExchangeQueryVersion queryVersion = requireQueryVersion(context, versionId);
        requirePlatformDataScopePermission(context, queryVersion.dataScope());
        ExchangeDataSourceVersion dataSourceVersion = requireDataSourceVersion(context, queryVersion);
        CanonicalDataScopeSet dataScopes = resolveDataScopes(context, queryVersion);
        SqlValidationResult validation = safetyValidator.validate(
                validationRequest(queryVersion, dataSourceVersion, dataScopes)
        );
        if (!validation.valid()) {
            throw ExchangeConfigurationException.invalidDefinition(validation.errorCode());
        }
        int previewRows = properties.getLimits().getPreviewRows();
        List<QueryPreviewColumn> columns = columns(queryVersion.outputSchemaJson());
        Set<String> sensitiveColumns = columns.stream()
                .filter(QueryPreviewColumn::sensitive)
                .map(QueryPreviewColumn::name)
                .collect(Collectors.toUnmodifiableSet());
        List<Map<String, Object>> rows = new ArrayList<>(previewRows);
        queryExecutor.stream(new SqlQueryRequest(context.appId(), context.tenantId(), queryVersion, dataSourceVersion, parameters == null ? Map.of() : parameters, Map.of(), dataScopes, properties.getLimits().getFetchSize(), previewRows, Duration.ofSeconds(queryVersion.queryTimeoutSeconds()), null, Objects.requireNonNull(versionBindings.get(), "versionBindings service must not be null").resolve(context, versionId).orElse(null), io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED,
                JdbcCredentialExecution.preview(context, versionId, queryVersion.contentDigest())), batch -> {
            for (Map<String, Object> row : batch) {
                if (rows.size() >= previewRows) {
                    return;
                }
                rows.add(mask(row, sensitiveColumns));
            }
        });
        QueryPreviewResult result = new QueryPreviewResult(columns, rows);
        log.info("exchangeQueryPreviewed tenantId={} queryId={} queryVersionId={} dataSourceId={} dataSourceVersionId={} columnCount={} sensitiveColumnCount={} rowCount={} previewLimit={}",
                context.tenantId(), queryVersion.queryId(), queryVersion.versionId(), dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionId(), columns.size(), sensitiveColumns.size(), rows.size(), previewRows);
        return result;
    }

    private ExchangeQueryVersion requireQueryVersion(SecurityContext context, Long versionId) {
        return (context.isSuperAdmin()
                ? queries.findAppSharedVersion(context.appId(), versionId).or(() ->
                        queries.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : queries.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY,
                        versionId
                ));
    }

    private ExchangeDataSourceVersion requireDataSourceVersion(
            SecurityContext context,
            ExchangeQueryVersion queryVersion
    ) {
        return (context.isSuperAdmin()
                ? dataSources.findAppSharedVersion(context.appId(), queryVersion.dataSourceVersionId()).or(() ->
                        dataSources.findVersionForManagement(
                                context.appId(),
                                context.tenantId(),
                                queryVersion.dataSourceVersionId()
                        ))
                : dataSources.findVersionForManagement(
                        context.appId(),
                        context.tenantId(),
                        queryVersion.dataSourceVersionId()
                ).or(() -> grantedSharedSourceVersion(context, queryVersion)))
                .filter(version -> version.dataSourceId().equals(queryVersion.dataSourceId()))
                .filter(version -> version.contentDigest().equals(queryVersion.dataSourceVersionDigest()))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        queryVersion.dataSourceVersionId()
                ));
    }

    private java.util.Optional<ExchangeDataSourceVersion> grantedSharedSourceVersion(
            SecurityContext context,
            ExchangeQueryVersion queryVersion
    ) {
        return dataSources.findForAcquisition(context.appId(), queryVersion.dataSourceId())
                .filter(source -> context.appId().equals(source.appId()) && source.enabled()
                        && source.scope() == io.saasforge.metadata.MetadataScope.APP)
                .filter(source -> dataSources.findActiveGrant(context.appId(), source.dataSourceId(), context.tenantId())
                        .filter(grant -> source.dataSourceId().equals(grant.dataSourceId())
                                && context.tenantId().equals(grant.tenantId())).isPresent())
                .flatMap(source -> dataSources.findVersionForAcquisition(context.appId(), source.dataSourceId(),
                        queryVersion.dataSourceVersionId(), queryVersion.dataSourceVersionDigest()))
                .filter(ExchangeDataSourceVersion::isExecutableWhenPinned);
    }

    private static SqlValidationRequest validationRequest(
            ExchangeQueryVersion queryVersion,
            ExchangeDataSourceVersion dataSourceVersion,
            CanonicalDataScopeSet dataScopes
    ) {
        return new SqlValidationRequest(
                queryVersion.sql(),
                queryVersion.dataScope(),
                dataSourceVersion,
                queryVersion.outputSchemaJson(),
                queryVersion.securityScopeContract(),
                dataScopes
        );
    }

    private CanonicalDataScopeSet resolveDataScopes(
            SecurityContext context,
            ExchangeQueryVersion queryVersion
    ) {
        if (queryVersion.securityScopeContract() == null) {
            return null;
        }
        return CanonicalDataScopeSet.resolve(
                context,
                queryVersion.securityScopeContract(),
                dataScopeProfiles
        );
    }

    private List<QueryPreviewColumn> columns(String outputSchemaJson) {
        try {
            JsonNode root = objectMapper.readTree(outputSchemaJson);
            if (!root.isArray()) {
                throw new IllegalArgumentException("output schema must be an array");
            }
            List<QueryPreviewColumn> columns = new ArrayList<>();
            for (JsonNode node : root) {
                if (!node.isObject()
                        || !node.has("name")
                        || !node.has("type")
                        || (node.has("sensitive") && !node.get("sensitive").isBoolean())) {
                    throw new IllegalArgumentException("output column schema is invalid");
                }
                java.util.Iterator<String> fields = node.propertyNames().iterator();
                while (fields.hasNext()) {
                    String field = fields.next();
                    if (!"name".equals(field) && !"type".equals(field) && !"sensitive".equals(field)) {
                        throw new IllegalArgumentException("output column schema is invalid");
                    }
                }
                String name = text(node, "name");
                String type = text(node, "type");
                boolean sensitive = node.path("sensitive").asBoolean(false);
                columns.add(new QueryPreviewColumn(name, type, sensitive));
            }
            return columns;
        } catch (Exception exception) {
            throw ExchangeConfigurationException.invalidDefinition("invalid output schema");
        }
    }

    private static String text(JsonNode node, String fieldName) {
        JsonNode value = node.get(fieldName);
        return value == null || value.isNull() ? "" : value.asText();
    }

    private static Map<String, Object> mask(Map<String, Object> row, Set<String> sensitiveColumns) {
        Map<String, Object> masked = new LinkedHashMap<>();
        row.forEach((key, value) -> masked.put(
                key,
                value == null || !sensitiveColumns.contains(key) ? value : MASKED_VALUE
        ));
        return masked;
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

    private static void requirePlatformDataScopePermission(SecurityContext context, QueryDataScope dataScope) {
        Objects.requireNonNull(dataScope, "dataScope");
        if (dataScope == QueryDataScope.PLATFORM) {
            ExchangeQueryPermissionSupport.requireExplicitPermission(context, ExchangePermissionCodes.QUERY_PLATFORM);
        }
    }
}
