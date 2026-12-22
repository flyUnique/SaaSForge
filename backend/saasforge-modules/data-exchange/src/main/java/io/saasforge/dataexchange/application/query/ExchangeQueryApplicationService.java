package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public class ExchangeQueryApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeQueryApplicationService.class);

    private final ExchangeQueryRepository queries;
    private final ExchangeDataSourceRepository dataSources;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final Supplier<QueryVersionBindingService> versionBindings;

    public ExchangeQueryApplicationService(ExchangeQueryRepository queries, ExchangeDataSourceRepository dataSources,
            Supplier<Long> idSupplier, Clock clock,
           Supplier<QueryVersionBindingService> versionBindings) {
        this.versionBindings = Objects.requireNonNull(versionBindings);
        this.queries = Objects.requireNonNull(queries, "queries");
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public ExchangeQuery create(SecurityContext context, CreateQueryCommand command) {
        requirePermission(context, ExchangePermissionCodes.QUERY_CREATE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ExchangeQuery query = ExchangeQuery.create(
                idSupplier.get(), context.appId(),
                command.queryCode(),
                command.scope(),
                tenantIdForScope(context, command.scope()),
                now
        );
        queries.saveQuery(context.appId(), query);
        logResourceDecision(context, query.queryId(), query.queryCode(), "CREATE", "SUCCESS", now);
        return query;
    }

    @Transactional(readOnly = true)
    public ExchangeQueryPage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            int pageNo,
            int pageSize
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        return queries.page(new ExchangeQueryPageQuery(
                context.appId(),
                context.tenantId(),
                keyword,
                enabled,
                pageNo,
                pageSize
        ));
    }

    @Transactional(readOnly = true)
    public ExchangeQueryPage pageForManagement(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            int pageNo,
            int pageSize
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        return queries.page(new ExchangeQueryPageQuery(
                context.appId(), context.tenantId(), keyword, enabled, pageNo, pageSize, true
        ));
    }

    @Transactional(readOnly = true)
    public Optional<Long> latestOpenVersionIdForManagement(SecurityContext context, Long queryId) {
        requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        return queries.findLatestOpenVersionIdForManagement(context.appId(), context.tenantId(), queryId);
    }

    @Transactional(readOnly = true)
    public ExchangeQuery get(SecurityContext context, Long queryId) {
        requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        return requireQuery(context, queryId);
    }

    @Transactional(readOnly = true)
    public ExchangeQueryVersion getVersion(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        return findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY,
                        versionId
                ));
    }

    @Transactional
    public VersionView createDraft(
            SecurityContext context,
            Long queryId,
            CreateQueryDraft definition
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_CREATE);
        Objects.requireNonNull(definition, "definition");
        ExchangeQuery query = requireQuery(context, queryId);
        requirePlatformDataScopePermission(context, definition.dataScope());
        if (query.scope() != MetadataScope.APP && definition.configRevisionId() != null) {
            throw ExchangeConfigurationException.invalidDefinition("fixed Query configuration requires platform scope");
        }
        QueryVersionBindingService bindingService = Objects.requireNonNull(versionBindings.get(), "versionBindings service must not be null");
        var binding = bindingService.configurationForDraft(context,
                query.currentPublishedVersionId(), definition.dataSourceVersionId(), definition.configRevisionId()).orElse(null);
        ExchangeDataSourceVersion dataSourceVersion = (query.scope() == MetadataScope.APP
                ? dataSources.findAppSharedVersion(context.appId(), definition.dataSourceVersionId())
                : dataSources.findVersion(context.appId(), context.tenantId(), definition.dataSourceVersionId()))
                .filter(version -> binding != null ? version.isExecutableWhenPinned()
                        : version.status() == ExchangeVersionStatus.PUBLISHED)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        definition.dataSourceVersionId()
                ));
        Instant now = clock.instant();
        QuerySecurityScopeContract securityScopeContract = contract(
                definition.securityScopeContract(), dataSourceVersion
        );
        ExchangeQueryVersion version = ExchangeQueryVersion.draft(
                idSupplier.get(),
                query.queryId(),
                queries.nextVersionNo(context.appId(), query.queryId()),
                ExchangeConfigSource.ONLINE,
                definition.sql(),
                definition.dataScope(),
                dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest(),
                securityScopeContract,
                definition.parameterSchemaJson(),
                definition.outputSchemaJson(),
                definition.maxRows(),
                definition.queryTimeoutSeconds(),
                context.actor().actorId(),
                now
        );
        queries.createVersion(context.appId(), version);
        bindingService.bindDraft(context, version, binding, now);
        logVersionDecision(context, query, version, "CREATE_DRAFT", "SUCCESS", now);
        return view(version);
    }

    @Transactional
    public VersionView updateDraft(
            SecurityContext context,
            Long versionId,
            String expectedContentDigest,
            String sql
    ) {
        requirePermission(context, ExchangePermissionCodes.QUERY_UPDATE);
        ExchangeQueryVersion current = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY,
                        versionId
                ));
        requirePlatformDataScopePermission(context, current.dataScope());
        ExchangeQueryVersion updated;
        try {
            updated = current.editSql(sql, context.actor().actorId(), clock.instant());
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!queries.updateDraft(context.appId(), updated, expectedContentDigest)) {
            throw ExchangeConfigurationException.concurrentModification();
        }
        log.info(
                "dataExchangeQueryVersionChanged tenantId={} queryId={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                updated.queryId(),
                updated.versionId(),
                updated.versionNo(),
                "UPDATE_DRAFT",
                "SUCCESS",
                context.actor().actorId(),
                context.traceId()
        );
        return view(updated);
    }

    @Transactional
    public void setEnabled(SecurityContext context, Long queryId, boolean enabled) {
        Objects.requireNonNull(context, "context");
        Instant now = clock.instant();
        String action = enabled ? "ENABLE" : "DISABLE";
        ExchangeQuery current;
        ExchangeQuery updated;
        try {
            requirePermission(context, ExchangePermissionCodes.QUERY_DISABLE);
            current = requireQuery(context, queryId);
            updated = enabled ? current.enable(now) : current.disable(now);
            boolean changed = current.scope() == MetadataScope.APP
                    ? queries.updateAppSharedEnabled(context.appId(), queryId, enabled, now)
                    : queries.updateEnabled(context.appId(), context.tenantId(), queryId, enabled, now);
            if (!changed) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        } catch (RuntimeException exception) {
            logResourceDecision(context, queryId, "UNRESOLVED", action, "FAILURE", now);
            throw exception;
        }
        logResourceDecision(context, updated.queryId(), updated.queryCode(), action, "SUCCESS", now);
    }

    private void logResourceDecision(
            SecurityContext context,
            Long queryId,
            String queryCode,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        log.info(
                "dataExchangeQueryChanged tenantId={} queryId={} queryCode={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                queryId,
                queryCode,
                action,
                outcome,
                context.actor().actorId(),
                context.traceId()
        );
    }

    private ExchangeQuery requireQuery(SecurityContext context, Long queryId) {
        ExchangeQuery query = (context.isSuperAdmin()
                ? queries.findAppShared(context.appId(), queryId).or(() ->
                        queries.findForManagement(context.appId(), context.tenantId(), queryId))
                : queries.findForManagement(context.appId(), context.tenantId(), queryId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY, queryId
                ));
        if (query.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
        return query;
    }

    private java.util.Optional<ExchangeQueryVersion> findVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? queries.findAppSharedVersion(context.appId(), versionId).or(() ->
                        queries.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : queries.findVersionForManagement(context.appId(), context.tenantId(), versionId);
    }

    private void logVersionDecision(
            SecurityContext context,
            ExchangeQuery query,
            ExchangeQueryVersion version,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        log.info(
                "dataExchangeQueryVersionChanged tenantId={} queryId={} queryCode={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                query.queryId(),
                query.queryCode(),
                version.versionId(),
                version.versionNo(),
                action,
                outcome,
                context.actor().actorId(),
                context.traceId()
        );
    }

    private static VersionView view(ExchangeQueryVersion version) {
        return new VersionView(
                ExchangeResourceType.QUERY,
                version.queryId(),
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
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

    private static Long tenantIdForScope(SecurityContext context, MetadataScope scope) {
        Objects.requireNonNull(scope, "scope");
        if (scope == MetadataScope.APP) {
            if (!context.isSuperAdmin()) {
                throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
            }
            return null;
        }
        return context.tenantId();
    }

    public record CreateQueryCommand(
            String queryCode,
            MetadataScope scope
    ) {
    }

    public record CreateQueryDraft(
            String sql,
            QueryDataScope dataScope,
            Long dataSourceVersionId,
            String parameterSchemaJson,
            String outputSchemaJson,
            int maxRows,
            int queryTimeoutSeconds,
            SecurityScopeContractDefinition securityScopeContract,
            Long configRevisionId
    ) {
    }

    public record SecurityScopeContractDefinition(
            String resourceCode,
            int contractVersion,
            QueryScopeEnforcementMode enforcementMode,
            java.util.Set<io.saasforge.security.DataScopeType> supportedDataScopeTypes,
            java.util.List<String> protectedRelationsOrViews,
            java.util.Set<String> requiredSessionKeys,
            String guardProfileCode,
            String requiredPermissionCode
    ) {
    }

    private static QuerySecurityScopeContract contract(
            SecurityScopeContractDefinition definition,
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        if (definition == null) {
            return null;
        }
        return new QuerySecurityScopeContract(
                definition.resourceCode(),
                definition.contractVersion(),
                definition.enforcementMode(),
                definition.supportedDataScopeTypes(),
                definition.protectedRelationsOrViews(),
                ExchangeDataSourceSecurityPolicyDigest.calculate(dataSourceVersion),
                definition.requiredSessionKeys(),
                definition.guardProfileCode(),
                definition.requiredPermissionCode()
        );
    }
}
