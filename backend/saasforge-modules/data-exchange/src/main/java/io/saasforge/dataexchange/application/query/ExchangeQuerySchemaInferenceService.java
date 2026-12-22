package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.SqlInferredOutputColumn;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;


import java.util.List;
import java.util.Objects;

public class ExchangeQuerySchemaInferenceService {

    private final ExchangeDataSourceRepository dataSources;
    private final SqlOutputSchemaInferer schemaInferer;

    public ExchangeQuerySchemaInferenceService(
            ExchangeDataSourceRepository dataSources,
            SqlOutputSchemaInferer schemaInferer
    ) {
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.schemaInferer = Objects.requireNonNull(schemaInferer, "schemaInferer");
    }

    public List<InferredQueryOutputColumn> infer(
            SecurityContext context,
            Long dataSourceVersionId,
            QueryDataScope dataScope,
            String sql
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_PREVIEW);
        Objects.requireNonNull(dataScope, "dataScope");
        requirePlatformDataScopePermission(context, dataScope);
        ExchangeDataSourceVersion dataSourceVersion = (context.isSuperAdmin()
                ? dataSources.findAppSharedVersion(context.appId(), dataSourceVersionId).or(() ->
                        dataSources.findVersionForManagement(context.appId(), context.tenantId(), dataSourceVersionId))
                : dataSources.findVersionForManagement(context.appId(), context.tenantId(), dataSourceVersionId))
                .filter(version -> version.status() == ExchangeVersionStatus.PUBLISHED)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        dataSourceVersionId
                ));
        return schemaInferer.infer(new SqlOutputSchemaInferenceRequest(
                        context.appId(),
                        sql,
                        dataScope,
                        dataSourceVersion,
                        context.tenantId(),
                        JdbcCredentialExecution.session(context, JdbcCredentialExecution.Operation.INFER)
                ))
                .stream()
                .map(ExchangeQuerySchemaInferenceService::from)
                .toList();
    }

    private static InferredQueryOutputColumn from(SqlInferredOutputColumn column) {
        return new InferredQueryOutputColumn(column.name(), column.type(), column.sensitive());
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

    private static void requirePlatformDataScopePermission(SecurityContext context, QueryDataScope dataScope) {
        if (dataScope == QueryDataScope.PLATFORM) {
            ExchangeQueryPermissionSupport.requireExplicitPermission(context, ExchangePermissionCodes.QUERY_PLATFORM);
        }
    }
}
