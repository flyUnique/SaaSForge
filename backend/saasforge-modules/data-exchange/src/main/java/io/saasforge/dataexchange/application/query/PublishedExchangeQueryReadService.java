package io.saasforge.dataexchange.application.query;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlConnectionBinding;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class PublishedExchangeQueryReadService {

    private static final int BI_MAX_ROWS = 10_000;
    private static final int BI_MAX_COLUMNS = 64;
    private static final int BI_MAX_CATALOG_ITEMS = 200;

    private final ExchangeQueryRepository queries;
    private final ExchangeDataSourceRepository dataSources;
    private final SqlSafetyValidator safetyValidator;
    private final SqlQueryExecutor queryExecutor;
    private final DataExchangeProperties properties;
    private final ObjectMapper objectMapper;
    private final DataScopeGuardProfileRegistry dataScopeProfiles;
    private final ExchangeReleaseAccessPort releaseAccess;
    private final QueryVersionBindingService versionBindings;

    public PublishedExchangeQueryReadService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator,
            SqlQueryExecutor queryExecutor,
            DataExchangeProperties properties,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry dataScopeProfiles
    ) {
        this(
                queries, dataSources, safetyValidator, queryExecutor, properties,
                objectMapper, dataScopeProfiles, ExchangeReleaseAccessPort.denyAll()
        );
    }

    public PublishedExchangeQueryReadService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator,
            SqlQueryExecutor queryExecutor,
            DataExchangeProperties properties,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry dataScopeProfiles,
            ExchangeReleaseAccessPort releaseAccess
    ) {
        this(queries, dataSources, safetyValidator, queryExecutor, properties, objectMapper,
                dataScopeProfiles, releaseAccess, null);
    }

    public PublishedExchangeQueryReadService(
            ExchangeQueryRepository queries, ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator, SqlQueryExecutor queryExecutor,
            DataExchangeProperties properties, ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry dataScopeProfiles, ExchangeReleaseAccessPort releaseAccess,
            QueryVersionBindingService versionBindings
    ) {
        this.queries = Objects.requireNonNull(queries, "queries");
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.safetyValidator = Objects.requireNonNull(safetyValidator, "safetyValidator");
        this.queryExecutor = Objects.requireNonNull(queryExecutor, "queryExecutor");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.dataScopeProfiles = Objects.requireNonNull(dataScopeProfiles, "dataScopeProfiles");
        this.releaseAccess = Objects.requireNonNull(releaseAccess, "releaseAccess");
        this.versionBindings = versionBindings;
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PublishedQueryCatalogItem lockCatalogItem(SecurityContext context, Long queryVersionId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("query publication locking requires an active transaction");
        }
        requireSupportedContext(context);
        var version = queries.findAppSharedVersion(context.appId(), queryVersionId).orElseThrow(() -> unavailable("query unavailable"));
        queries.lockPlatform(context.appId(), version.queryId()).orElseThrow(() -> unavailable("query unavailable"));
        return getCatalogItem(context, queryVersionId);
    }

    @Transactional(readOnly = true)
    public PublishedQuerySelection getPublishedSelection(SecurityContext context, Long queryVersionId) {
        requireSupportedContext(context);
        try {
            ExchangeQueryVersion version = queries.findVersion(context.appId(), context.tenantId(), queryVersionId)
                    .filter(value -> value.status() == ExchangeVersionStatus.PUBLISHED && value.dataScope() == QueryDataScope.TENANT)
                    .orElseThrow(() -> unavailable("published query selection is unavailable"));
            ExchangeQuery query = queries.findAppShared(context.appId(), version.queryId())
                    .or(() -> queries.findForManagement(context.appId(), context.tenantId(), version.queryId()))
                    .filter(value -> context.appId().equals(value.appId()) && value.enabled()
                            && version.versionId().equals(value.currentPublishedVersionId())
                            && (value.scope() == MetadataScope.APP || context.tenantId().equals(value.tenantId())))
                    .orElseThrow(() -> unavailable("published query selection is unavailable"));
            ExchangeDataSource source = dataSources.findForAcquisition(context.appId(), version.dataSourceId())
                    .or(() -> dataSources.findForManagement(context.appId(), context.tenantId(), version.dataSourceId()))
                    .filter(value -> context.appId().equals(value.appId()) && value.enabled()
                            && (value.scope() == MetadataScope.APP || context.tenantId().equals(value.tenantId()))
                            && (query.scope() != MetadataScope.APP || value.scope() == MetadataScope.APP))
                    .orElseThrow(() -> unavailable("published query selection source is unavailable"));
            ExchangeDataSourceVersion sourceVersion = (source.scope() == MetadataScope.APP
                    ? dataSources.findVersionForAcquisition(context.appId(), source.dataSourceId(),
                            version.dataSourceVersionId(), version.dataSourceVersionDigest())
                    : dataSources.findVersion(context.appId(), context.tenantId(), version.dataSourceVersionId()))
                    .filter(value -> value.dataSourceId().equals(source.dataSourceId()) && value.isExecutableWhenPinned()
                            && value.versionId().equals(version.dataSourceVersionId())
                            && value.contentDigest().equals(version.dataSourceVersionDigest()))
                    .orElseThrow(() -> unavailable("published query selection source is unavailable"));
            if (source.scope() == MetadataScope.APP) {
                dataSources.findActiveGrant(context.appId(), source.dataSourceId(), context.tenantId())
                        .filter(value -> value.dataSourceId().equals(source.dataSourceId()) && value.tenantId().equals(context.tenantId()))
                        .orElseThrow(() -> unavailable("published query selection grant is unavailable"));
            }
            requireApprovedIsolation(version.securityScopeContract(), sourceVersion);
            return new PublishedQuerySelection(query.queryId(), version.versionId(), query.scope(), version.dataScope());
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            throw ExchangeConfigurationException.notFound(ExchangeResourceType.QUERY, queryVersionId);
        }
    }

    @Transactional(readOnly = true)
    public PublishedQueryCatalogItem getCatalogItem(SecurityContext context, Long queryVersionId) {
        requireSupportedContext(context);
        ResolvedQuery resolved = resolvePinned(context, queryVersionId, false, true);
        requireSharedCatalog(resolved);
        requireCurrentCatalogVersion(resolved.query(), resolved);
        return catalogItem(resolved);
    }

    /** Exact immutable native selection, with a stored target binding and current security admission. */
    @Transactional(readOnly = true)
    public PublishedQueryCatalogItem getPinnedCatalogItem(SecurityContext context, Long queryVersionId) {
        requireSupportedContext(context);
        var resolved = resolvePinned(context, queryVersionId, false, true);
        requireSharedCatalog(resolved);
        if (resolved.connectionBinding() == null) throw unavailable("pinned publication binding is unavailable");
        return catalogItem(resolved);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PublishedQueryCatalogItem lockPinnedCatalogItem(SecurityContext context, Long queryVersionId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("query publication locking requires an active transaction");
        }
        requireSupportedContext(context);
        var version = queries.findAppSharedVersion(context.appId(), queryVersionId)
                .orElseThrow(() -> unavailable("query unavailable"));
        if (versionBindings == null) throw unavailable("pinned publication binding is unavailable");
        versionBindings.lockStored(context, queryVersionId);
        queries.lockPlatform(context.appId(), version.queryId()).orElseThrow(() -> unavailable("query unavailable"));
        return getPinnedCatalogItem(context, queryVersionId);
    }

    @Transactional(readOnly = true)
    public List<PublishedQueryCatalogItem> listCatalog(SecurityContext context) {
        requireSupportedContext(context);
        List<ExchangeQuery> candidates = queries.listPlatformPublishedForTenant(
                context.appId(),
                context.tenantId(),
                BI_MAX_CATALOG_ITEMS + 1
        );
        if (candidates.size() > BI_MAX_CATALOG_ITEMS) {
            throw unavailable("published query catalog candidate limit exceeded");
        }
        List<PublishedQueryCatalogItem> result = new ArrayList<>();
        for (ExchangeQuery query : candidates) {
            try {
                ResolvedQuery resolved = resolvePinned(context, query.currentPublishedVersionId(), false, true);
                requireSharedCatalog(resolved);
                requireCurrentCatalogVersion(query, resolved);
                result.add(catalogItem(resolved));
            } catch (RuntimeException ignored) {
                // Catalog visibility is fail-closed per definition.
            }
        }
        return List.copyOf(result);
    }

    @Transactional(readOnly = true)
    public PublishedQueryExecutionStamp resolveExecutionStamp(
            SecurityContext context,
            Long queryVersionId
    ) {
        requireSupportedContext(context);
        return stamp(context, resolvePinned(context, queryVersionId));
    }

    /** Rechecks the original accepted stamp while the caller holds the source version, configuration and grant locks. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireLockedExecutionStamp(SecurityContext context, Long queryVersionId, Long selectedRevisionId,
            String acceptedDigest) {
        requireSupportedContext(context);
        if (!queries.lockExecutionVersion(context.appId(), context.tenantId(), queryVersionId)) {
            throw unavailable("published query is unavailable");
        }
        var resolved = resolvePinned(context, queryVersionId, false, true);
        if ((resolved.connectionBinding() != null && !Objects.equals(selectedRevisionId, resolved.connectionBinding().configRevisionId()))
                || !constantTimeEquals(stamp(context, resolved).digest(), acceptedDigest)) {
            throw unavailable("published query execution stamp changed");
        }
    }

    /** Storage admission uses the accepted data authorization without opening a database connection. */
    @Transactional(readOnly = true)
    public PublishedQueryExecutionStamp requireExportFileStamp(SecurityContext context, Long queryVersionId, String acceptedDigest) {
        requireSupportedContext(context);
        var current = stamp(context, resolvePinned(context, queryVersionId, false, true));
        if (!constantTimeEquals(current.digest(), acceptedDigest)) {
            throw unavailable("published query execution stamp changed");
        }
        return current;
    }

    /** Ordinary exports carry source and grant facts even when the query has no fixed JDBC revision. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockOrdinaryExportSource(PublishedQueryExecutionStamp stamp) {
        if (!dataSources.lockExecutionSource(stamp.appId(), stamp.tenantId(), stamp.dataSourceId(),
                stamp.dataSourceVersionId(), stamp.grantId())) {
            throw unavailable("published query data source is unavailable");
        }
    }

    /** Shared analytics keep the App publication contract even when ordinary export supports tenant-owned queries. */
    @Transactional(readOnly = true)
    public PublishedQueryExecutionStamp resolveSharedExecutionStamp(SecurityContext context, Long queryVersionId) {
        requireSupportedContext(context);
        var resolved = resolvePinned(context, queryVersionId);
        requireSharedCatalog(resolved);
        return stamp(context, resolved);
    }

    /** Delegation never supplies a SYS_USER identity to a public SQL execution. */
    @Transactional(readOnly = true)
    public PublishedQueryShareAuthority captureSharedAuthority(SecurityContext context, Long queryVersionId) {
        requireSupportedContext(context);
        if (context.actor() == null
                || context.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                || context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER) {
            throw new IllegalArgumentException("EXCHANGE_SHARE_SCOPE_UNSUPPORTED");
        }
        var resolved = resolvePinned(context, queryVersionId);
        requireSharedCatalog(resolved);
        var contract = resolved.queryVersion().securityScopeContract();
        if (contract.enforcementMode() != io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD
                || !io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract.FIRST_PHASE_GUARD_PROFILE_CODE
                        .equals(contract.guardProfileCode())
                || !contract.requiredSessionKeys().isEmpty()
                || !safetyValidator.supportsIndependentShare(resolved.queryVersion().sql())
                || resolved.dataScopes().grants().stream().anyMatch(grant ->
                        grant.scopeType() != io.saasforge.security.DataScopeType.ALL
                                && grant.scopeType() != io.saasforge.security.DataScopeType.DEPARTMENT)) {
            throw new IllegalArgumentException("EXCHANGE_SHARE_SCOPE_UNSUPPORTED");
        }
        return new PublishedQueryShareAuthority(queryVersionId, resolved.queryVersion().contentDigest(),
                contract.contentDigest(), resolved.dataScopes(), contract.requiredPermissionCode());
    }

    @Transactional(readOnly = true)
    public PublishedQueryExecutionStamp resolveReleaseExecutionStamp(
            SecurityContext context,
            Long bindingId,
            Long queryVersionId,
            boolean validationOnly
    ) {
        requireSupportedContext(context);
        requirePositive(bindingId, "bindingId");
        requirePositive(queryVersionId, "queryVersionId");
        var binding = releaseAccess.requireAllowed(context, bindingId, queryVersionId, validationOnly);
        return stamp(context, resolvePinned(context, queryVersionId, true, false, binding));
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PublishedQueryResult execute(
            SecurityContext context,
            PublishedQueryExecutionRequest request,
            PublishedQueryExecutionStamp expectedStamp
    ) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(expectedStamp, "expectedStamp");
        requireSupportedContext(context);
        if (!request.queryVersionId().equals(expectedStamp.queryVersionId())
                || !context.appId().equals(expectedStamp.appId())
                || !context.tenantId().equals(expectedStamp.tenantId())) {
            throw staleStamp();
        }

        return executeRevalidated(context, request, expectedStamp.digest(), null, false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PublishedQueryResult execute(
            SecurityContext context,
            PublishedQueryExecutionRequest request,
            String expectedStampDigest
    ) {
        Objects.requireNonNull(request, "request");
        requireSupportedContext(context);
        requireDigest(expectedStampDigest, "expectedStampDigest");
        return executeRevalidated(context, request, expectedStampDigest, null, false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PublishedQueryResult executeShared(SecurityContext context, PublishedQueryExecutionRequest request, String expectedStampDigest) {
        Objects.requireNonNull(request, "request");
        requireSupportedContext(context);
        requireDigest(expectedStampDigest, "expectedStampDigest");
        return executeRevalidated(context, request, expectedStampDigest, null, false, true);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PublishedQueryResult executeRelease(
            SecurityContext context,
            Long bindingId,
            PublishedQueryExecutionRequest request,
            String expectedStampDigest,
            boolean validationOnly
    ) {
        Objects.requireNonNull(request, "request");
        requireSupportedContext(context);
        requirePositive(bindingId, "bindingId");
        requireDigest(expectedStampDigest, "expectedStampDigest");
        return executeRevalidated(
                context, request, expectedStampDigest, bindingId, validationOnly);
    }

    private PublishedQueryResult executeRevalidated(
            SecurityContext context,
            PublishedQueryExecutionRequest request,
            String expectedStampDigest,
            Long bindingId,
            boolean validationOnly
    ) {

        return executeRevalidated(context,request,expectedStampDigest,bindingId,validationOnly,false);
    }
    private PublishedQueryResult executeRevalidated(SecurityContext context,PublishedQueryExecutionRequest request,
            String expectedStampDigest,Long bindingId,boolean validationOnly,boolean sharedOnly) {
        ResolvedQuery resolved = revalidate(context, request.queryVersionId(), request.maxRows(),
                request.queryTimeoutSeconds(), expectedStampDigest, bindingId, validationOnly);
        if (sharedOnly) {
            requireSharedCatalog(resolved);
        }

        PublishedQueryResult.Buffer result = PublishedQueryResult.buffer(
                resolved.columns()
        );
        queryExecutor.stream(new SqlQueryRequest(context.appId(), context.tenantId(), resolved.queryVersion(), resolved.dataSourceVersion(), request.parameters(), Map.of(), resolved.dataScopes(), properties.getLimits().getFetchSize(), request.maxRows(), Duration.ofSeconds(request.queryTimeoutSeconds()), result, resolved.connectionBinding(), io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.BUFFERED,
                new JdbcCredentialExecution(context, JdbcCredentialExecution.Operation.QUERY, request.queryVersionId(),
                        resolved.queryVersion().contentDigest(), bindingId, validationOnly, null, null, null, context.tenantId())), ignored -> { });
        return result.finish();
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void streamExport(SecurityContext context, PublishedQueryExportRequest request,
            String expectedStampDigest, io.saasforge.dataexchange.application.port.RowBatchConsumer consumer) {
        streamExport(context, request, expectedStampDigest, null, consumer);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void streamExport(SecurityContext context, PublishedQueryExportRequest request,
            String expectedStampDigest, AsyncJob job, io.saasforge.dataexchange.application.port.RowBatchConsumer consumer) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(consumer, "consumer");
        requireSupportedContext(context);
        requireDigest(expectedStampDigest, "expectedStampDigest");
        ResolvedQuery resolved = revalidate(context, request.queryVersionId(), request.maxRows(),
                request.queryTimeoutSeconds(), expectedStampDigest, null, false);
        io.saasforge.dataexchange.application.port.SqlResultReadGuard guard = new io.saasforge.dataexchange.application.port.SqlResultReadGuard() {
            private int count;
            @Override
            public void validateColumns(java.util.List<String> columnNames) {
                if (!resolved.columns().stream().map(PublishedQueryColumn::name).toList().equals(columnNames)) {
                    throw PublishedQueryResultException.undeclaredColumn();
                }
            }
            @Override
            public Map<String, Object> validateAndNormalizeRow(Map<String, Object> row) {
                if (++count > request.maxRows()) throw PublishedQueryResultException.rowLimit();
                return PublishedQueryResult.bounded(resolved.columns(), java.util.List.of(row)).rows().getFirst();
            }
        };
        queryExecutor.stream(new SqlQueryRequest(context.appId(), context.tenantId(), resolved.queryVersion(), resolved.dataSourceVersion(), request.parameters(), Map.of(), resolved.dataScopes(), properties.getLimits().getFetchSize(), request.maxRows(), Duration.ofSeconds(request.queryTimeoutSeconds()), guard, resolved.connectionBinding(), io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.STREAMING,
                new JdbcCredentialExecution(context, JdbcCredentialExecution.Operation.EXPORT, request.queryVersionId(),
                        resolved.queryVersion().contentDigest(), null, false, job, expectedStampDigest, null, context.tenantId())), consumer);
    }

    private ResolvedQuery revalidate(SecurityContext context, Long queryVersionId, int maxRows,
            int queryTimeoutSeconds, String expectedStampDigest, Long bindingId, boolean validationOnly) {
        ResolvedQuery resolved;
        PublishedQueryExecutionStamp currentStamp;
        try {
            if (bindingId == null) {
                resolved = resolvePinned(context, queryVersionId);
            } else {
                var binding = releaseAccess.requireAllowed(context, bindingId, queryVersionId, validationOnly);
                resolved = resolvePinned(context, queryVersionId, true, false, binding);
            }
            currentStamp = stamp(context, resolved);
        } catch (RuntimeException exception) {
            throw staleStamp();
        }
        if (!constantTimeEquals(currentStamp.digest(), expectedStampDigest)) {
            throw staleStamp();
        }
        if (maxRows > resolved.queryVersion().maxRows()) {
            throw new IllegalArgumentException("published query maxRows exceeds approved query limit");
        }
        if (queryTimeoutSeconds > resolved.queryVersion().queryTimeoutSeconds()) {
            throw new IllegalArgumentException(
                    "published query timeout exceeds approved query limit");
        }

        return resolved;
    }

    private ResolvedQuery resolvePinned(SecurityContext context, Long queryVersionId) {
        return resolvePinned(context, queryVersionId, false);
    }

    private ResolvedQuery resolvePinned(
            SecurityContext context,
            Long queryVersionId,
            boolean releaseBound
    ) {
        return resolvePinned(context, queryVersionId, releaseBound, false);
    }

    private ResolvedQuery resolvePinned(SecurityContext context, Long queryVersionId, boolean releaseBound, boolean storedOnly) {
        return resolvePinned(context, queryVersionId, releaseBound, storedOnly, null);
    }

    private ResolvedQuery resolvePinned(SecurityContext context, Long queryVersionId, boolean releaseBound, boolean storedOnly,
            io.saasforge.dataexchange.application.port.SqlConnectionBinding installationBinding) {
        requirePositive(queryVersionId, "queryVersionId");
        ExchangeQueryVersion queryVersion = queries.findVersion(context.appId(), context.tenantId(), queryVersionId)
                .orElseThrow(() -> unavailable("published query version is unavailable"));
        ExchangeQuery query = queries.findAppShared(context.appId(), queryVersion.queryId())
                .or(() -> queries.findForManagement(context.appId(), context.tenantId(), queryVersion.queryId()))
                .orElseThrow(() -> unavailable("published query is unavailable"));
        if ((query.scope() == MetadataScope.TENANT && !context.tenantId().equals(query.tenantId()))
                || (releaseBound && query.scope() != MetadataScope.APP)
                || (!query.enabled() && !releaseBound)
                || !queryVersion.queryId().equals(query.queryId()) || !queryVersion.versionId().equals(queryVersionId)) {
            throw unavailable("published query is unavailable");
        }
        if (!queryVersion.isExecutableWhenPinned()) {
            throw unavailable("published query version is not executable when pinned");
        }
        if (queryVersion.dataScope() != QueryDataScope.TENANT) {
            throw unavailable("published query does not enforce tenant scope");
        }
        QuerySecurityScopeContract contract = queryVersion.securityScopeContract();
        if (contract == null || !contract.contentDigest().equals(
                queryVersion.securityScopeContractDigest())) {
            throw unavailable("published query security contract is unavailable");
        }

        ExchangeDataSource dataSource = dataSources.findForAcquisition(context.appId(), queryVersion.dataSourceId())
                .or(() -> dataSources.findForManagement(context.appId(), context.tenantId(), queryVersion.dataSourceId()))
                .orElseThrow(() -> unavailable("published query data source is unavailable"));
        if (!dataSource.dataSourceId().equals(queryVersion.dataSourceId()) || !dataSource.enabled()
                || (dataSource.scope() == MetadataScope.TENANT && !context.tenantId().equals(dataSource.tenantId()))
                || (query.scope() == MetadataScope.APP && dataSource.scope() != MetadataScope.APP)) {
            throw unavailable("published query data source is unavailable");
        }
        ExchangeDataSourceVersion dataSourceVersion = (dataSource.scope() == MetadataScope.APP
                ? dataSources.findVersionForAcquisition(context.appId(), queryVersion.dataSourceId(),
                        queryVersion.dataSourceVersionId(), queryVersion.dataSourceVersionDigest())
                : dataSources.findVersion(context.appId(), context.tenantId(), queryVersion.dataSourceVersionId()))
                .filter(version -> version.dataSourceId().equals(dataSource.dataSourceId())
                        && version.versionId().equals(queryVersion.dataSourceVersionId())
                        && version.contentDigest().equals(queryVersion.dataSourceVersionDigest()))
                .orElseThrow(() -> unavailable("published query data source version is unavailable"));
        if (!dataSourceVersion.isExecutableWhenPinned()) {
            throw unavailable("published query data source version is not executable when pinned");
        }
        requireApprovedIsolation(contract, dataSourceVersion);
        ExchangeDataSourceTenantGrant grant = null;
        if (dataSource.scope() == MetadataScope.APP) {
            grant = dataSources.findActiveGrant(context.appId(), dataSource.dataSourceId(), context.tenantId())
                    .orElseThrow(() -> unavailable("published query data source grant is unavailable"));
            if (!dataSource.dataSourceId().equals(grant.dataSourceId()) || !context.tenantId().equals(grant.tenantId())) {
                throw unavailable("published query data source grant is unavailable");
            }
        }
        CanonicalDataScopeSet dataScopes = CanonicalDataScopeSet.resolve(
                context, contract, dataScopeProfiles
        );
        List<PublishedQueryColumn> columns = columns(queryVersion.outputSchemaJson());
        if (!safetyValidator.validate(new SqlValidationRequest(
                queryVersion.sql(), queryVersion.dataScope(), dataSourceVersion,
                queryVersion.outputSchemaJson(), contract, dataScopes
        )).valid()) {
            throw unavailable("published query safety validation failed");
        }
        return new ResolvedQuery(
                query, queryVersion, dataSource, dataSourceVersion, grant, dataScopes, columns,
                releaseBound ? Objects.requireNonNull(installationBinding, "EXCHANGE_RELEASE_CONFIGURATION_BINDING_REQUIRED")
                        : versionBindings == null ? null : (storedOnly ? versionBindings.resolveStored(context, queryVersionId)
                            : versionBindings.resolve(context, queryVersionId)).orElse(null)
        );
    }

    private static void requireSharedCatalog(ResolvedQuery resolved) {
        if (resolved.query().scope() != MetadataScope.APP
                || resolved.dataSource().scope() != MetadataScope.APP) {
            throw unavailable("published catalog query must be App shared");
        }
    }

    private void requireCurrentCatalogVersion(ExchangeQuery listedQuery, ResolvedQuery resolved) {
        if (!listedQuery.equals(resolved.query())
                || !resolved.queryVersion().versionId().equals(
                        resolved.query().currentPublishedVersionId())
                || resolved.queryVersion().status() != ExchangeVersionStatus.PUBLISHED
                || (resolved.connectionBinding() == null && (!resolved.dataSourceVersion().versionId().equals(
                        resolved.dataSource().currentPublishedVersionId())
                || resolved.dataSourceVersion().status() != ExchangeVersionStatus.PUBLISHED))) {
            throw unavailable("published query is not current");
        }
    }

    private static void requireApprovedIsolation(
            QuerySecurityScopeContract contract,
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        TenantIsolationMode requiredMode = contract.enforcementMode()
                == QueryScopeEnforcementMode.DATABASE_POLICY
                ? TenantIsolationMode.DATABASE_POLICY
                : TenantIsolationMode.SQL_GUARD;
        if (dataSourceVersion.tenantIsolationMode() != requiredMode
                || !contract.dataSourceSecurityPolicyDigest().equals(
                        ExchangeDataSourceSecurityPolicyDigest.calculate(dataSourceVersion))) {
            throw unavailable("published query security policy does not match data source");
        }
    }

    private List<PublishedQueryColumn> columns(String outputSchemaJson) {
        try {
            JsonNode root = objectMapper.readTree(outputSchemaJson);
            if (root == null || !root.isArray() || root.isEmpty()
                    || root.size() > BI_MAX_COLUMNS) {
                throw new IllegalArgumentException("invalid published query output schema");
            }
            List<PublishedQueryColumn> columns = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (JsonNode node : root) {
                if (!node.isObject()
                        || !node.has("name")
                        || !node.get("name").isTextual()
                        || !node.has("type")
                        || !node.get("type").isTextual()
                        || (node.has("sensitive") && !node.get("sensitive").isBoolean())
                        || !fieldsAllowed(node)) {
                    throw new IllegalArgumentException("invalid published query output schema");
                }
                PublishedQueryColumn column = new PublishedQueryColumn(
                        node.get("name").textValue(),
                        node.get("type").textValue(),
                        node.path("sensitive").asBoolean(false)
                );
                if (column.sensitive() || !names.add(column.name())) {
                    throw new IllegalArgumentException("invalid published query output schema");
                }
                columns.add(column);
            }
            return List.copyOf(columns);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("invalid published query output schema", exception);
        }
    }

    private static boolean fieldsAllowed(JsonNode node) {
        java.util.Iterator<String> fields = node.propertyNames().iterator();
        while (fields.hasNext()) {
            String field = fields.next();
            if (!"name".equals(field) && !"type".equals(field) && !"sensitive".equals(field)) {
                return false;
            }
        }
        return true;
    }

    private static PublishedQueryCatalogItem catalogItem(ResolvedQuery resolved) {
        QuerySecurityScopeContract contract = resolved.queryVersion().securityScopeContract();
        return new PublishedQueryCatalogItem(
                resolved.query().queryId(),
                resolved.query().queryCode(),
                resolved.queryVersion().versionId(),
                resolved.queryVersion().versionNo(),
                resolved.queryVersion().contentDigest(),
                resolved.dataSource().dataSourceId(),
                resolved.dataSourceVersion().versionId(),
                resolved.dataSourceVersion().contentDigest(),
                resolved.queryVersion().parameterSchemaJson(),
                resolved.queryVersion().outputSchemaJson(),
                Math.min(resolved.queryVersion().maxRows(), BI_MAX_ROWS),
                resolved.queryVersion().queryTimeoutSeconds(),
                contract.resourceCode(),
                contract.enforcementMode(),
                resolved.queryVersion().securityScopeContractDigest()
        );
    }

    private static PublishedQueryExecutionStamp stamp(
            SecurityContext context,
            ResolvedQuery resolved
    ) {
        return PublishedQueryExecutionStamp.create(
                context.appId(), context.tenantId(),
                resolved.query().queryId(), resolved.queryVersion().versionId(),
                resolved.queryVersion().contentDigest(), resolved.query().stateVersion(),
                resolved.queryVersion().status(), resolved.queryVersion().archiveReason(),
                resolved.queryVersion().pinnedExecutionAllowed(),
                resolved.dataSource().dataSourceId(), resolved.dataSourceVersion().versionId(),
                resolved.dataSourceVersion().contentDigest(), resolved.dataSource().stateVersion(),
                resolved.dataSourceVersion().status(), resolved.dataSourceVersion().archiveReason(),
                resolved.dataSourceVersion().pinnedExecutionAllowed(),
                resolved.query().scope(), resolved.query().tenantId(),
                resolved.dataSource().scope(), resolved.dataSource().tenantId(),
                resolved.grant() == null ? null : resolved.grant().grantId(),
                resolved.grant() == null ? null : resolved.grant().grantVersion(),
                resolved.queryVersion().securityScopeContractDigest(),
                resolved.dataScopes().fingerprint(),
                resolved.connectionBinding() == null ? null : resolved.connectionBinding().configRevisionId(),
                resolved.connectionBinding() == null ? null : resolved.connectionBinding().bindingDigest()
        );
    }

    private static boolean constantTimeEquals(String current, String expected) {
        return MessageDigest.isEqual(
                current.getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII)
        );
    }

    private static void requireSupportedContext(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null
                || context.appId() <= 0
                || context.tenantId() == null
                || context.tenantId() <= 0) {
            throw unavailable("published query context is unavailable");
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireDigest(String value, String name) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 value");
        }
    }

    private static IllegalStateException unavailable(String message) {
        return new IllegalStateException(message);
    }

    private static IllegalStateException staleStamp() {
        return new IllegalStateException("published query execution stamp is stale");
    }

    private record ResolvedQuery(
            ExchangeQuery query,
            ExchangeQueryVersion queryVersion,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion dataSourceVersion,
            ExchangeDataSourceTenantGrant grant,
            CanonicalDataScopeSet dataScopes,
            List<PublishedQueryColumn> columns,
            SqlConnectionBinding connectionBinding
    ) {
    }
}
