package io.saasforge.dataexchange.application.query;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeQueryRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryEntityConverter;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcDataScopeBinder;
import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlQueryExecutor;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.port.RowBatchConsumer;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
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
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PublishedExchangeQueryReadServiceTest {

    private static final Long TENANT_ID = 41L;
    private static final Long APP_ID = 2L;
    private static final Long QUERY_ID = 101L;
    private static final Long QUERY_VERSION_ID = 111L;
    private static final Long DATA_SOURCE_ID = 201L;
    private static final Long DATA_SOURCE_VERSION_ID = 211L;
    private static final Instant NOW = Instant.parse("2026-08-10T01:00:00Z");

    private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
    private final ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
    private final SqlSafetyValidator validator = mock(SqlSafetyValidator.class);
    private final SqlQueryExecutor executor = mock(SqlQueryExecutor.class);
    private final AtomicReference<ExchangeQuery> query = new AtomicReference<>();
    private final AtomicReference<ExchangeQueryVersion> queryVersion = new AtomicReference<>();
    private final AtomicReference<ExchangeDataSource> dataSource = new AtomicReference<>();
    private final AtomicReference<ExchangeDataSourceVersion> dataSourceVersion = new AtomicReference<>();
    private final AtomicReference<ExchangeDataSourceTenantGrant> grant = new AtomicReference<>();
    private PublishedExchangeQueryReadService service;

    @BeforeEach
    void setUp() {
        ExchangeDataSourceVersion publishedSource = publishedDataSourceVersion(TenantIsolationMode.SQL_GUARD);
        dataSourceVersion.set(publishedSource);
        dataSource.set(new ExchangeDataSource(DATA_SOURCE_ID, APP_ID, "reporting", MetadataScope.APP, null, DATA_SOURCE_VERSION_ID, true, NOW, NOW, 2L));
        queryVersion.set(publishedQueryVersion(publishedSource, outputSchema(false)));
        query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null, QUERY_VERSION_ID, true, NOW, NOW, 3L));
        grant.set(new ExchangeDataSourceTenantGrant(301L, DATA_SOURCE_ID, TENANT_ID, 701L, NOW, 4L));

        when(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201))
                .thenAnswer(invocation -> grant.get() == null ? List.of() : List.of(query.get()));
        when(queries.findAppShared(APP_ID, QUERY_ID)).thenAnswer(invocation -> Optional.ofNullable(query.get()));
        when(queries.findAppSharedVersion(APP_ID, QUERY_VERSION_ID)).thenAnswer(invocation -> Optional.ofNullable(queryVersion.get()));
        when(queries.findVersion(APP_ID, TENANT_ID, QUERY_VERSION_ID))
                .thenAnswer(invocation -> Optional.ofNullable(queryVersion.get()));
        when(dataSources.findForAcquisition(APP_ID, DATA_SOURCE_ID))
                .thenAnswer(invocation -> Optional.ofNullable(dataSource.get()));
        when(dataSources.findVersionForAcquisition(eq(APP_ID), eq(DATA_SOURCE_ID), eq(DATA_SOURCE_VERSION_ID), any()))
                .thenAnswer(invocation -> Optional.ofNullable(dataSourceVersion.get())
                        .filter(value -> value.contentDigest().equals(invocation.getArgument(3))));
        when(dataSources.findActiveGrant(APP_ID, DATA_SOURCE_ID, TENANT_ID))
                .thenAnswer(invocation -> Optional.ofNullable(grant.get()));
        when(validator.validate(any())).thenReturn(SqlValidationResult.accepted());
        when(validator.supportsIndependentShare(any())).thenAnswer(invocation ->
                new io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlSafetyValidator(
                        new tools.jackson.databind.json.JsonMapper()).supportsIndependentShare(invocation.getArgument(0)));
        service = new PublishedExchangeQueryReadService(
                queries, dataSources, validator, executor, new DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper(), DataScopeGuardProfileRegistry.firstPhase()
        );
    }

    @Test
    void capturesOnlyNativeGrantedAuthorityWithoutExecutingSqlAndRetainsArchivedPins() {
        var authority = service.captureSharedAuthority(context(), QUERY_VERSION_ID);
        assertThat(authority.queryVersionId()).isEqualTo(QUERY_VERSION_ID);
        assertThat(authority.queryDigest()).isEqualTo(queryVersion.get().contentDigest());
        assertThat(authority.scopes().grants()).containsExactly(
                new io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant(DataScopeType.ALL, null));
        queryVersion.set(queryVersion.get().archive(704L, NOW.plusSeconds(3)));
        query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null,
                999L, true, NOW, NOW, 4L));
        assertThat(service.captureSharedAuthority(context(), QUERY_VERSION_ID).queryVersionId()).isEqualTo(QUERY_VERSION_ID);
        grant.set(null);
        assertThatThrownBy(() -> service.captureSharedAuthority(context(), QUERY_VERSION_ID)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(executor);
    }

    @Test
    void refusesSelfAuthorityBeforeItCanBeDelegatedToAnotherPrincipal() {
        var source = dataSourceVersion.get();
        var contract = new QuerySecurityScopeContract("record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.SELF), List.of("reporting.record_fact"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(source), Set.of(), "first-phase-v1");
        queryVersion.set(ExchangeQueryVersion.draft(QUERY_VERSION_ID, QUERY_ID, 1, ExchangeConfigSource.ONLINE,
                "select 7 as value from reporting.record_fact where tenant_id=:__tenantId and owner_id=:__principalId",
                QueryDataScope.TENANT, DATA_SOURCE_ID, DATA_SOURCE_VERSION_ID, source.contentDigest(), contract,
                "{\"type\":\"object\"}", outputSchema(false), 100, 30, 701L, NOW)
                .submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2)));
        var original = context();
        var self = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(), Set.of(), Set.of(),
                List.of(new SecurityDataScope("record:record", DataScopeType.SELF, null)), "self-share");
        assertThatThrownBy(() -> service.captureSharedAuthority(self, QUERY_VERSION_ID))
                .hasMessage("EXCHANGE_SHARE_SCOPE_UNSUPPORTED");
        verifyNoInteractions(executor);
    }

    @Test
    void refusesPersonalTrustedParametersEvenWhenTheEffectiveScopeIsAll() {
        var source = dataSourceVersion.get();
        var contract = queryVersion.get().securityScopeContract();
        queryVersion.set(ExchangeQueryVersion.draft(QUERY_VERSION_ID, QUERY_ID, 1, ExchangeConfigSource.ONLINE,
                "select 7 as value from reporting.record_fact where tenant_id=:__tenantId and :__allScope=true "
                        + "and (owner_id=:__principalId or :__principalId is null)",
                QueryDataScope.TENANT, DATA_SOURCE_ID, DATA_SOURCE_VERSION_ID, source.contentDigest(), contract,
                "{\"type\":\"object\"}", outputSchema(false), 100, 30, 701L, NOW)
                .submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2)));
        assertThatThrownBy(() -> service.captureSharedAuthority(context(), QUERY_VERSION_ID))
                .hasMessage("EXCHANGE_SHARE_SCOPE_UNSUPPORTED");
        verifyNoInteractions(executor);
    }

    @Test
    void departmentDelegationKeepsItsOrgCeilingAndUsesTheGrantAsTheExecutionPrincipal() {
        var source = dataSourceVersion.get();
        var contract = new QuerySecurityScopeContract("record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(source), Set.of(), "first-phase-v1");
        queryVersion.set(ExchangeQueryVersion.draft(QUERY_VERSION_ID, QUERY_ID, 1, ExchangeConfigSource.ONLINE,
                "select 7 as value from reporting.record_fact where tenant_id=:__tenantId and org_id in (:__orgIds)",
                QueryDataScope.TENANT, DATA_SOURCE_ID, DATA_SOURCE_VERSION_ID, source.contentDigest(), contract,
                "{\"type\":\"object\"}", outputSchema(false), 100, 30, 701L, NOW)
                .submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2)));
        var original = context();
        var department = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(), Set.of(), Set.of(),
                List.of(new SecurityDataScope("record:record", DataScopeType.DEPARTMENT, null)),
                501L, Set.of(501L), Set.of(), "department-share", io.saasforge.security.AuthenticationMethod.BEARER);
        var captured = service.captureSharedAuthority(department, QUERY_VERSION_ID);
        var delegated = new SecurityContext(original.tenantContext(), original.appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 71L, "Share", null), Set.of(), Set.of(),
                List.of(new SecurityDataScope("record:record", DataScopeType.DEPARTMENT, null)),
                null, Set.copyOf(captured.scopes().orgIds()), Set.of(), "grant-share",
                io.saasforge.security.AuthenticationMethod.SHARE_LINK);
        var delegatedScopes = io.saasforge.dataexchange.application.security.CanonicalDataScopeSet.resolve(delegated, contract);
        var parameters = new JdbcDataScopeBinder(new PostgresSessionContext(), new tools.jackson.databind.json.JsonMapper(),
                DataScopeGuardProfileRegistry.firstPhase())
                .trustedParameters(APP_ID, TENANT_ID, delegatedScopes, contract);
        assertThat(delegatedScopes.principalId()).isEqualTo(71L);
        assertThat(parameters).containsEntry("__orgIds", List.of(501L)).containsEntry("__principalId", null)
                .containsEntry("__allScope", false);
        assertThat(service.resolveSharedExecutionStamp(delegated, QUERY_VERSION_ID)).isNotNull();
        verifyNoInteractions(executor);
    }

    @Test
    void selectionReadOnlyDoesNotRequireExecutionDataScope() {
        var original = context();
        var reader = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(),
                Set.of(), Set.of("data-exchange:query:read"), List.of(), "metadata-reader");
        assertThat(service.getPublishedSelection(reader, QUERY_VERSION_ID).metadataScope()).isEqualTo(MetadataScope.APP);
        assertThatThrownBy(() -> service.resolveExecutionStamp(reader, QUERY_VERSION_ID))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(executor);
    }

    @Test
    void selectionKeepsAnApprovedPinnedSourceAfterSupersession() {
        dataSourceVersion.set(dataSourceVersion.get().archive(703L, NOW.plusSeconds(3)));
        dataSource.set(new ExchangeDataSource(DATA_SOURCE_ID, APP_ID, "reporting", MetadataScope.APP,
                null, 999L, true, NOW, NOW, 3L));
        assertThat(service.getPublishedSelection(context(), QUERY_VERSION_ID).versionId()).isEqualTo(QUERY_VERSION_ID);
        verifyNoInteractions(executor);
    }

    @Test
    void publishedSelectionAllowsGrantedSharedMetadataWithoutExposingTheManagementBody() {
        var selection = service.getPublishedSelection(context(), QUERY_VERSION_ID);
        assertThat(selection.queryId()).isEqualTo(QUERY_ID);
        assertThat(selection.versionId()).isEqualTo(QUERY_VERSION_ID);
        assertThat(selection.metadataScope()).isEqualTo(MetadataScope.APP);
        assertThat(selection.dataScope()).isEqualTo(QueryDataScope.TENANT);
        verifyNoInteractions(executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("ownedContexts")
    void publishedSelectionAllowsOnlyTheExactPrivateOwner(long app, long tenant) {
        var owner = ownedTenant(app, tenant);
        var selection = service.getPublishedSelection(owner, QUERY_VERSION_ID);
        assertThat(selection.metadataScope()).isEqualTo(MetadataScope.TENANT);
        assertThat(selection.versionId()).isEqualTo(QUERY_VERSION_ID);
        assertThatThrownBy(() -> service.getPublishedSelection(scopedContext(app == APP_ID ? 83L : APP_ID, tenant), QUERY_VERSION_ID))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        assertThatThrownBy(() -> service.getPublishedSelection(scopedContext(app, tenant == TENANT_ID ? 42L : TENANT_ID), QUERY_VERSION_ID))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        verifyNoInteractions(executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"GRANT_REVOKED", "DISABLED", "NON_CURRENT", "PLATFORM", "OTHER_APP", "OTHER_TENANT"})
    void publishedSelectionRejectsUnavailableAndNonTenantContracts(String change) {
        SecurityContext requested = context();
        switch (change) {
            case "GRANT_REVOKED" -> grant.set(null);
            case "DISABLED" -> query.set(query.get().disable(NOW.plusSeconds(3)));
            case "NON_CURRENT" -> query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query",
                    MetadataScope.APP, null, 999L, true, NOW, NOW, 3L));
            case "PLATFORM" -> queryVersion.set(publishedQueryVersion(dataSourceVersion.get(),
                    outputSchema(false), "record:record", QueryDataScope.PLATFORM));
            case "OTHER_APP" -> requested = scopedContext(83L, TENANT_ID);
            case "OTHER_TENANT" -> requested = scopedContext(APP_ID, 42L);
            default -> throw new IllegalArgumentException(change);
        }
        SecurityContext target = requested;
        assertThatThrownBy(() -> service.getPublishedSelection(target, QUERY_VERSION_ID))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        verifyNoInteractions(executor);
    }

    @Test
    void exportUsesTheSameAdmissionAndDeclaredScalarGuardWithStreamingDelivery() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        List<List<Map<String, Object>>> batches = new java.util.ArrayList<>();
        doAnswer(invocation -> {
            io.saasforge.dataexchange.application.port.SqlQueryRequest request = invocation.getArgument(0);
            RowBatchConsumer consumer = invocation.getArgument(1);
            assertThat(request.deliveryMode()).isEqualTo(
                    io.saasforge.dataexchange.application.port.SqlResultDeliveryMode.STREAMING);
            assertThat(request.appId()).isEqualTo(APP_ID);
            assertThat(request.tenantId()).isEqualTo(TENANT_ID);
            request.resultReadGuard().validateColumns(List.of("value"));
            consumer.accept(List.of(request.resultReadGuard().validateAndNormalizeRow(Map.of("value", 7L))));
            assertThatThrownBy(() -> request.resultReadGuard().validateAndNormalizeRow(Map.of("undeclared", 7L)))
                    .isInstanceOf(PublishedQueryResultException.class);
            return null;
        }).when(executor).stream(any(), any());
        service.streamExport(context(), new PublishedQueryExportRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12),
                stamp.digest(), batches::add);
        assertThat(batches).singleElement().satisfies(batch -> assertThat(batch).containsExactly(Map.of("value", 7L)));
    }

    @Test
    void exportRejectsChangedGrantBeforeSqlAndOutputConsumer() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        grant.set(null);
        RowBatchConsumer consumer = mock(RowBatchConsumer.class);
        assertThatThrownBy(() -> service.streamExport(context(),
                new PublishedQueryExportRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12), stamp.digest(), consumer))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor, consumer);
    }

    @Test
    void fixedLocalBindingChangesStampAndReachesSqlExecution() {
        PublishedQueryExecutionStamp unbound = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        QueryVersionBindingService bindings = mock(QueryVersionBindingService.class);
        when(bindings.resolve(any(), eq(QUERY_VERSION_ID))).thenAnswer(invocation -> Optional.of(
                new io.saasforge.dataexchange.application.port.SqlConnectionBinding(
                        invocation.getArgument(0), 311L, "a".repeat(64))));
        service = new PublishedExchangeQueryReadService(queries, dataSources, validator, executor,
                new DataExchangeProperties(), new tools.jackson.databind.json.JsonMapper(), DataScopeGuardProfileRegistry.firstPhase(),
                ExchangeReleaseAccessPort.denyAll(), bindings);
        PublishedQueryExecutionStamp fixed = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        assertThat(fixed.configRevisionId()).isEqualTo(311L);
        assertThat(fixed.digest()).isNotEqualTo(unbound.digest());
        streamOneRow();
        service.execute(context(), new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12), fixed);
        org.mockito.ArgumentCaptor<io.saasforge.dataexchange.application.port.SqlQueryRequest> request =
                org.mockito.ArgumentCaptor.forClass(io.saasforge.dataexchange.application.port.SqlQueryRequest.class);
        verify(executor).stream(request.capture(), any());
        assertThat(request.getValue().connectionBinding().configRevisionId()).isEqualTo(311L);
        when(bindings.resolve(any(), eq(QUERY_VERSION_ID)))
                .thenThrow(new IllegalStateException("DATA_SOURCE_CONFIG_REVISION_DRIFT"));
        assertThatThrownBy(() -> service.resolveExecutionStamp(context(), QUERY_VERSION_ID))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_DRIFT");
        reset(executor);
        assertThatThrownBy(() -> service.execute(context(),
                new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12), fixed))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }

    @Test
    void sealedLegacyScopeContractIsRejectedByRepositoryBeforeProviderOrSqlExecution() {
        QueryMapper queryMapper = mock(QueryMapper.class);
        QueryVersionMapper versionMapper = mock(QueryVersionMapper.class);
        QueryEntityConverter converter = new QueryEntityConverter();
        var persistedQueries = new MybatisExchangeQueryRepository(queryMapper, versionMapper);
        var connections = mock(DataSourceConnectionFactory.class);
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        var profiles = DataScopeGuardProfileRegistry.firstPhase();
        var sqlExecutor = new JdbcSqlQueryExecutor(connections, validator, objectMapper,
                new JdbcDataScopeBinder(new PostgresSessionContext(), objectMapper, profiles));
        var releaseAccess = mock(ExchangeReleaseAccessPort.class);
        var releaseService = new PublishedExchangeQueryReadService(persistedQueries, dataSources, validator,
                sqlExecutor, new DataExchangeProperties(), objectMapper, profiles, releaseAccess);
        ExchangeQueryVersion published = queryVersion.get();
        ExchangeQueryVersion sealed = ExchangeQueryVersion.draft(
                published.versionId(), published.queryId(), published.versionNo(), ExchangeConfigSource.ONLINE, published.sql(),
                published.dataScope(), published.dataSourceId(), published.dataSourceVersionId(),
                published.dataSourceVersionDigest(), published.securityScopeContract(),
                published.parameterSchemaJson(), published.outputSchemaJson(), published.maxRows(),
                published.queryTimeoutSeconds(), 701L, NOW.plusSeconds(5)
        ).seal();

        for (String retiredScope : List.of("CHANNEL_OWN", "SUPPLIER_OWN", "CUSTOMER_OWN", "COMPANY_MEMBER")) {
            var persisted = converter.toEntity(sealed);
            String legacyContract = sealed.securityScopeContract().canonicalJson()
                    .replace("\"supportedDataScopeTypes\":[\"ALL\"]",
                            "\"supportedDataScopeTypes\":[\"" + retiredScope + "\"]");
            assertThat(legacyContract).contains(retiredScope);
            String contractDigest = ExchangeContentDigest.sha256(legacyContract);
            String contentDigest = ExchangeContentDigest.sha256(sealed.source(), sealed.sql(), sealed.dataScope(),
                    sealed.dataSourceId(), sealed.dataSourceVersionId(), sealed.dataSourceVersionDigest(),
                    sealed.parameterSchemaJson(), sealed.outputSchemaJson(), sealed.maxRows(),
                    sealed.queryTimeoutSeconds(), legacyContract, contractDigest);
            persisted.setSecurityScopeContractJson(legacyContract);
            persisted.setSecurityScopeContractDigest(contractDigest);
            persisted.setContentDigest(contentDigest);
            when(versionMapper.selectVisibleVersion(APP_ID, TENANT_ID, QUERY_VERSION_ID)).thenReturn(persisted);

            assertThatThrownBy(() -> releaseService.resolveReleaseExecutionStamp(
                    context(), 901L, QUERY_VERSION_ID, false
            )).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("securityScopeContract must be valid canonical JSON")
                    .hasRootCauseMessage("No enum constant io.saasforge.security.DataScopeType." + retiredScope);
            assertThatThrownBy(() -> releaseService.executeRelease(context(), 901L,
                    new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12), "a".repeat(64), false))
                    .hasMessage("published query execution stamp is stale");
            assertThat(persisted.getStatus()).isEqualTo("SEALED");
            assertThat(persisted.getSecurityScopeContractJson()).isEqualTo(legacyContract);
            assertThat(persisted.getSecurityScopeContractDigest()).isEqualTo(contractDigest);
            assertThat(persisted.getContentDigest()).isEqualTo(contentDigest);
        }

        verifyNoInteractions(queryMapper, dataSources, validator, connections);
    }

    @Test
    void fixedHistoricalSourceRemainsVisibleButGrantAndConfigurationAreRechecked() {
        var bindings = mock(QueryVersionBindingService.class);
        when(bindings.resolve(any(), eq(QUERY_VERSION_ID))).thenReturn(Optional.of(
                new io.saasforge.dataexchange.application.port.SqlConnectionBinding(context(), 311L, "a".repeat(64))));
        when(bindings.resolveStored(any(), eq(QUERY_VERSION_ID))).thenReturn(Optional.of(
                new io.saasforge.dataexchange.application.port.SqlConnectionBinding(context(), 311L, "a".repeat(64))));
        var bound = new PublishedExchangeQueryReadService(queries, dataSources, validator,
                executor, new DataExchangeProperties(), new tools.jackson.databind.json.JsonMapper(), DataScopeGuardProfileRegistry.firstPhase(),
                ExchangeReleaseAccessPort.denyAll(), bindings);
        dataSourceVersion.set(dataSourceVersion.get().archive(ExchangeArchiveReason.SUPERSEDED, 701L, NOW.plusSeconds(3)));
        assertThat(bound.listCatalog(context())).hasSize(1);
        var warm = bound.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        grant.set(null);
        assertThat(bound.listCatalog(context())).isEmpty();
        assertThatThrownBy(() -> bound.execute(context(), new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 12), warm))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }

    @Test
    void publicationLocksTheTrustedAppQueryBeforeCheckingItsCurrentHead() {
        when(queries.lockPlatform(APP_ID, QUERY_ID)).thenAnswer(i -> Optional.of(query.get()));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(service.lockCatalogItem(context(), QUERY_VERSION_ID).queryVersionId()).isEqualTo(QUERY_VERSION_ID);
            verify(queries).lockPlatform(APP_ID, QUERY_ID);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clear();
        }
        assertThatThrownBy(() -> service.lockCatalogItem(context(), QUERY_VERSION_ID))
                .hasMessage("query publication locking requires an active transaction");
    }

    @Test
    void exactCatalogLookupRetainsGrantChecksWithoutScanningCatalog() {
        assertThat(service.getCatalogItem(context(), QUERY_VERSION_ID).queryVersionId()).isEqualTo(QUERY_VERSION_ID);
        verify(queries, never()).listPlatformPublishedForTenant(any(), any(), org.mockito.ArgumentMatchers.anyInt());
        grant.set(null);
        assertThatThrownBy(() -> service.getCatalogItem(context(), QUERY_VERSION_ID)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void explicitPinnedPublicationSelectionKeepsExactHistoryAndRejectsRevokedPolicy() {
        var bindings = mock(QueryVersionBindingService.class);
        when(bindings.resolveStored(any(), eq(QUERY_VERSION_ID))).thenReturn(Optional.of(
                new io.saasforge.dataexchange.application.port.SqlConnectionBinding(context(),311L,"a".repeat(64))));
        var bound = new PublishedExchangeQueryReadService(queries,dataSources,validator,executor,new DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper(),DataScopeGuardProfileRegistry.firstPhase(),ExchangeReleaseAccessPort.denyAll(),bindings);
        queryVersion.set(queryVersion.get().archive(ExchangeArchiveReason.SUPERSEDED,801L,NOW.plusSeconds(3)));
        assertThatThrownBy(() -> bound.getCatalogItem(context(),QUERY_VERSION_ID)).hasMessage("published query is not current");
        assertThat(bound.getPinnedCatalogItem(context(),QUERY_VERSION_ID).queryVersionId()).isEqualTo(QUERY_VERSION_ID);
        queryVersion.set(queryVersion.get().securityRevoke(802L,NOW.plusSeconds(4)));
        assertThatThrownBy(() -> bound.getPinnedCatalogItem(context(),QUERY_VERSION_ID))
                .hasMessage("published query version is not executable when pinned");
        verifyNoInteractions(executor);
    }

    @Test
    void catalogContainsOnlyCurrentBiEligibleQueriesWithoutSecrets() {
        List<PublishedQueryCatalogItem> items = service.listCatalog(context());

        assertThat(items).extracting(PublishedQueryCatalogItem::queryCode)
                .containsExactly("test_bi_query");
        PublishedQueryCatalogItem item = items.getFirst();
        assertThat(item.queryId()).isEqualTo(QUERY_ID);
        assertThat(item.dataSourceId()).isEqualTo(DATA_SOURCE_ID);
        assertThat(item.securityScopeContractDigest())
                .isEqualTo(queryVersion.get().securityScopeContractDigest());
        assertThat(item.toString()).doesNotContain("select", "reporting-ref", "password", "grantId");
    }

    @Test
    void catalogAcceptsExactCandidateMaximumAndFailsClosedOnOverflow() {
        when(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201))
                .thenReturn(Collections.nCopies(200, query.get()));

        assertThat(service.listCatalog(context())).hasSize(200);

        when(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201))
                .thenReturn(Collections.nCopies(201, query.get()));
        assertThatThrownBy(() -> service.listCatalog(context()))
                .hasMessage("published query catalog candidate limit exceeded");
    }

    @Test
    void catalogRejectsNonCurrentDisabledContractDriftAndSensitiveDefinitions() {
        assertCatalogEmptyAfter(() -> query.set(query.get().disable(NOW.plusSeconds(1))));
        assertCatalogEmptyAfter(() -> dataSource.set(dataSource.get().disable(NOW.plusSeconds(1))));
        assertCatalogEmptyAfter(() -> query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null, 999L, true, NOW, NOW, 3L)));
        assertCatalogEmptyAfter(() -> grant.set(null));
        assertCatalogEmptyAfter(() -> queryVersion.set(
                publishedQueryVersion(dataSourceVersion.get(), outputSchema(true))));
        assertCatalogEmptyAfter(() -> dataSourceVersion.set(
                publishedDataSourceVersion(TenantIsolationMode.TENANT_DEDICATED)));
    }

    @Test
    void stampContainsEveryAuthoritativeGenerationAndDeterministicDigest() {
        PublishedQueryExecutionStamp first = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        PublishedQueryExecutionStamp second = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);

        assertThat(first).isEqualTo(second);
        assertThat(first.appId()).isEqualTo(context().appId());
        assertThat(first.tenantId()).isEqualTo(TENANT_ID);
        assertThat(first.queryId()).isEqualTo(QUERY_ID);
        assertThat(first.queryStateVersion()).isEqualTo(3L);
        assertThat(first.dataSourceStateVersion()).isEqualTo(2L);
        assertThat(first.grantId()).isEqualTo(301L);
        assertThat(first.grantVersion()).isEqualTo(4L);
        assertThat(first.canonicalScopeFingerprint()).hasSize(64);
        assertThat(first.digest()).matches("[0-9a-f]{64}");
        assertThat(first.toString()).doesNotContain("select", "reporting-ref", "password");
    }

    @Test
    void executeRevalidatesBeforeExecutorInteractionAndRejectsEveryStampGenerationChange() {
        assertStaleAfter(() -> query.set(query.get().disable(NOW.plusSeconds(1))));
        assertStaleAfter(() -> dataSource.set(dataSource.get().disable(NOW.plusSeconds(1))));
        assertStaleAfter(() -> grant.set(null));
        assertStaleAfter(() -> grant.set(new ExchangeDataSourceTenantGrant(
                302L, DATA_SOURCE_ID, TENANT_ID, 701L, NOW.plusSeconds(1), 0L)));
        assertStaleAfter(() -> grant.set(new ExchangeDataSourceTenantGrant(
                301L, DATA_SOURCE_ID, TENANT_ID, 701L, NOW.plusSeconds(1), 5L)));
        assertStaleAfter(() -> grant.set(new ExchangeDataSourceTenantGrant(
                301L, 999L, TENANT_ID, 701L, NOW.plusSeconds(1), 4L)));
        assertStaleAfter(() -> query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null, QUERY_VERSION_ID, true, NOW, NOW.plusSeconds(1), 4L)));
        assertStaleAfter(() -> dataSource.set(new ExchangeDataSource(DATA_SOURCE_ID, APP_ID, "reporting", MetadataScope.APP, null, DATA_SOURCE_VERSION_ID, true, NOW, NOW.plusSeconds(1), 3L)));
    }

    @Test
    void executeRejectsContractAndSourcePolicyDriftBeforeExecutorInteraction() {
        assertStaleAfter(() -> queryVersion.set(
                publishedQueryVersion(dataSourceVersion.get(), outputSchema(false), "order:record")));
        assertStaleAfter(() -> dataSourceVersion.set(
                publishedDataSourceVersion(TenantIsolationMode.DATABASE_POLICY)));
    }

    @Test
    void executesExactPinnedSupersededAndRetiredVersionsButRejectsSecurityRevocation() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        queryVersion.set(queryVersion.get().archive(
                ExchangeArchiveReason.SUPERSEDED, 801L, NOW.plusSeconds(3)));
        dataSourceVersion.set(dataSourceVersion.get().archive(
                ExchangeArchiveReason.RETIRED, 801L, NOW.plusSeconds(3)));
        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 30), stamp
        )).hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
        PublishedQueryExecutionStamp pinnedStamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        streamOneRow();

        PublishedQueryResult result = service.execute(
                context(), new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 30), pinnedStamp
        );

        assertThat(result.rows()).containsExactly(row("value", 7L));
        assertThat(stamp.digest()).isNotEqualTo(pinnedStamp.digest());
        verify(executor).stream(any(), any());

        reset(executor);
        queryVersion.set(queryVersion.get().securityRevoke(802L, NOW.plusSeconds(4)));
        assertThatThrownBy(() -> service.resolveExecutionStamp(context(), QUERY_VERSION_ID))
                .hasMessage("published query version is not executable when pinned");
        verifyNoInteractions(executor);
    }

    @Test
    void sealedCandidateCannotExecuteEvenWithReleaseAdmission() {
        ExchangeReleaseAccessPort access = mock(ExchangeReleaseAccessPort.class);
        PublishedExchangeQueryReadService releaseService = new PublishedExchangeQueryReadService(
                queries, dataSources, validator, executor, new DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper(), DataScopeGuardProfileRegistry.firstPhase(), access
        );
        ExchangeQueryVersion published = queryVersion.get();
        queryVersion.set(ExchangeQueryVersion.draft(
                published.versionId(), published.queryId(), published.versionNo(), ExchangeConfigSource.ONLINE,
                published.sql(), published.dataScope(), published.dataSourceId(),
                published.dataSourceVersionId(), published.dataSourceVersionDigest(),
                published.securityScopeContract(), published.parameterSchemaJson(),
                published.outputSchemaJson(), published.maxRows(),
                published.queryTimeoutSeconds(), 701L, NOW.plusSeconds(5)
        ).seal());
        query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null, 999L, false, NOW, NOW.plusSeconds(5), 4L));

        assertThatThrownBy(() -> releaseService.resolveExecutionStamp(context(), QUERY_VERSION_ID))
                .hasMessage("published query is unavailable");

        assertThatThrownBy(() -> releaseService.resolveReleaseExecutionStamp(context(), 901L, QUERY_VERSION_ID, true))
                .hasMessage("published query version is not executable when pinned");
        verifyNoInteractions(executor);
        verify(access).requireAllowed(context(), 901L, QUERY_VERSION_ID, true);
    }

    @Test
    void executeRejectsMismatchedRequestAndStampBeforeExecutorInteraction() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);

        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(999L, Map.of(), 1_000, 30), stamp))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }

    @Test
    void digestExecutionRevalidatesEveryGenerationBeforeExecutorInteraction() {
        assertDigestStaleAfter(() -> query.set(query.get().disable(NOW.plusSeconds(1))));
        assertDigestStaleAfter(() -> dataSource.set(
                dataSource.get().disable(NOW.plusSeconds(1))));
        assertDigestStaleAfter(() -> grant.set(null));
        assertDigestStaleAfter(() -> grant.set(new ExchangeDataSourceTenantGrant(
                301L, DATA_SOURCE_ID, TENANT_ID, 701L, NOW.plusSeconds(1), 5L)));
        assertDigestStaleAfter(() -> queryVersion.set(
                queryVersion.get().securityRevoke(802L, NOW.plusSeconds(2))));
    }

    @Test
    void digestExecutionRejectsWrongVersionAndStaleDigestWithoutExecutorInteraction() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);

        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(999L, Map.of(), 1_000, 12),
                stamp.digest()))
                .hasMessage("published query execution stamp is stale");
        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(
                        QUERY_VERSION_ID, Map.of(), 1_000, 12), "f".repeat(64)))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }

    @Test
    void digestExecutionUsesRequestedBoundedTimeout() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        streamOneRow();

        PublishedQueryResult result = service.execute(
                context(), new PublishedQueryExecutionRequest(
                        QUERY_VERSION_ID, Map.of(), 500, 12), stamp.digest());

        assertThat(result.rows()).containsExactly(row("value", 7L));
        org.mockito.ArgumentCaptor<io.saasforge.dataexchange.application.port.SqlQueryRequest>
                request = org.mockito.ArgumentCaptor.forClass(
                        io.saasforge.dataexchange.application.port.SqlQueryRequest.class);
        verify(executor).stream(request.capture(), any());
        assertThat(request.getValue().maxRows()).isEqualTo(500);
        assertThat(request.getValue().timeout()).isEqualTo(Duration.ofSeconds(12));
    }

    @Test
    void requestedTimeoutCannotExceedApprovedQueryLimit() {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);

        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(
                        QUERY_VERSION_ID, Map.of(), 500, 31), stamp.digest()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("published query timeout exceeds approved query limit");
        verifyNoInteractions(executor);
    }

    private void assertCatalogEmptyAfter(Runnable mutation) {
        ExchangeQuery originalQuery = query.get();
        ExchangeQueryVersion originalVersion = queryVersion.get();
        ExchangeDataSource originalSource = dataSource.get();
        ExchangeDataSourceVersion originalSourceVersion = dataSourceVersion.get();
        ExchangeDataSourceTenantGrant originalGrant = grant.get();
        mutation.run();
        assertThat(service.listCatalog(context())).isEmpty();
        query.set(originalQuery);
        queryVersion.set(originalVersion);
        dataSource.set(originalSource);
        dataSourceVersion.set(originalSourceVersion);
        grant.set(originalGrant);
    }

    private void assertStaleAfter(Runnable mutation) {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        mutation.run();
        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(QUERY_VERSION_ID, Map.of(), 1_000, 30), stamp))
                .hasMessage("published query execution stamp is stale");
        verify(executor, never()).stream(any(), any());
        reset(executor);
        setUp();
    }

    private void assertDigestStaleAfter(Runnable mutation) {
        PublishedQueryExecutionStamp stamp = service.resolveExecutionStamp(context(), QUERY_VERSION_ID);
        mutation.run();
        assertThatThrownBy(() -> service.execute(
                context(), new PublishedQueryExecutionRequest(
                        QUERY_VERSION_ID, Map.of(), 1_000, 12), stamp.digest()))
                .hasMessage("published query execution stamp is stale");
        verify(executor, never()).stream(any(), any());
        reset(executor);
        setUp();
    }

    private void streamOneRow() {
        doAnswer(invocation -> {
            io.saasforge.dataexchange.application.port.SqlQueryRequest request =
                    invocation.getArgument(0);
            request.resultReadGuard().validateColumns(List.of("value"));
            request.resultReadGuard().validateAndNormalizeRow(row("value", 7L));
            return null;
        }).when(executor).stream(any(), any());
    }

    private static ExchangeDataSourceVersion publishedDataSourceVersion(TenantIsolationMode mode) {
        return ExchangeDataSourceVersion.draft(
                DATA_SOURCE_VERSION_ID, DATA_SOURCE_ID, 1, ExchangeConfigSource.ONLINE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, "reporting-ref", "{}",
                "{\"statementTimeout\":30000}", mode, 701L, NOW
        ).submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2));
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> ownedContexts() {
        return java.util.stream.Stream.of(2L,83L).flatMap(app -> java.util.stream.Stream.of(41L,42L)
                .map(tenant -> org.junit.jupiter.params.provider.Arguments.of(app,tenant)));
    }
    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("ownedContexts")
    void ownTenantPublishedQueryReadsAndStreamsWithoutAnInventedGrant(long app,long tenant) {
        var original=ownedTenant(app,tenant);
        var stamp=service.resolveExecutionStamp(original,QUERY_VERSION_ID);
        assertThat(stamp.appId()).isEqualTo(app);assertThat(stamp.tenantId()).isEqualTo(tenant);
        assertThat(stamp.grantId()).isNull();assertThat((Object)stamp.grantVersion()).isNull();
        List<List<Map<String,Object>>> output=new java.util.ArrayList<>();
        doAnswer(call -> {
            io.saasforge.dataexchange.application.port.SqlQueryRequest request=call.getArgument(0);
            assertThat(request.appId()).isEqualTo(app);assertThat(request.tenantId()).isEqualTo(tenant);
            request.resultReadGuard().validateColumns(List.of("value"));
            ((RowBatchConsumer)call.getArgument(1)).accept(List.of(request.resultReadGuard().validateAndNormalizeRow(Map.of("value",7L))));return null;
        }).when(executor).stream(any(),any());
        service.streamExport(original,new PublishedQueryExportRequest(QUERY_VERSION_ID,Map.of(),1000,12),stamp.digest(),output::add);
        assertThat(output).containsExactly(List.of(Map.of("value",7L)));
        verify(dataSources,never()).findActiveGrant(any(),any(),any());
    }
    @Test void ownTenantStampCannotRunInAnotherAppOrTenantOrAgainstACandidate() {
        var original=ownedTenant(APP_ID,TENANT_ID);var stamp=service.resolveExecutionStamp(original,QUERY_VERSION_ID);
        for(var changed:List.of(scopedContext(83L,TENANT_ID),scopedContext(APP_ID,42L))) {
            assertThatThrownBy(()->service.execute(changed,new PublishedQueryExecutionRequest(QUERY_VERSION_ID,Map.of(),1000,12),stamp))
                    .hasMessage("published query execution stamp is stale");
            assertThatThrownBy(()->service.resolveExecutionStamp(changed,QUERY_VERSION_ID)).isInstanceOf(IllegalStateException.class);
        }
        var published=queryVersion.get();
        queryVersion.set(ExchangeQueryVersion.draft(published.versionId(),published.queryId(),published.versionNo(),published.source(),published.sql(),
                published.dataScope(),published.dataSourceId(),published.dataSourceVersionId(),published.dataSourceVersionDigest(),published.securityScopeContract(),
                published.parameterSchemaJson(),published.outputSchemaJson(),published.maxRows(),published.queryTimeoutSeconds(),701L,NOW).seal());
        assertThatThrownBy(()->service.execute(original,new PublishedQueryExecutionRequest(QUERY_VERSION_ID,Map.of(),1000,12),stamp.digest()))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }
    @Test void ownTenantAccessFactsCannotSilentlyBecomeSharedAppGrantFacts() {
        var original=ownedTenant(APP_ID,TENANT_ID);var own=service.resolveExecutionStamp(original,QUERY_VERSION_ID);
        query.set(new ExchangeQuery(QUERY_ID, APP_ID, "test_bi_query", MetadataScope.APP, null, QUERY_VERSION_ID, true, NOW, NOW, 3L));
        dataSource.set(new ExchangeDataSource(DATA_SOURCE_ID, APP_ID, "reporting", MetadataScope.APP, null, DATA_SOURCE_VERSION_ID, true, NOW, NOW, 2L));
        grant.set(new ExchangeDataSourceTenantGrant(301L,DATA_SOURCE_ID,TENANT_ID,701L,NOW,4L));
        when(queries.findAppShared(APP_ID,QUERY_ID)).thenAnswer(call -> Optional.of(query.get()));
        when(dataSources.findForAcquisition(APP_ID,DATA_SOURCE_ID)).thenAnswer(call -> Optional.of(dataSource.get()));
        var shared=service.resolveExecutionStamp(original,QUERY_VERSION_ID);
        assertThat(shared.digest()).isNotEqualTo(own.digest());assertThat(shared.grantId()).isEqualTo(301L);
        assertThatThrownBy(()->service.execute(original,new PublishedQueryExecutionRequest(QUERY_VERSION_ID,Map.of(),1000,12),own.digest()))
                .hasMessage("published query execution stamp is stale");
        verifyNoInteractions(executor);
    }
    @Test void ownTenantMetadataDoesNotEnterTheAppSharedBiCatalog() {
        var original=ownedTenant(APP_ID,TENANT_ID);
        assertThatThrownBy(()->service.getCatalogItem(original,QUERY_VERSION_ID)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->service.resolveSharedExecutionStamp(original,QUERY_VERSION_ID)).hasMessage("published catalog query must be App shared");
        var own=service.resolveExecutionStamp(original,QUERY_VERSION_ID);
        assertThatThrownBy(()->service.executeShared(original,new PublishedQueryExecutionRequest(QUERY_VERSION_ID,Map.of(),1000,12),own.digest()))
                .hasMessage("published catalog query must be App shared");
        verifyNoInteractions(executor);
    }
    private SecurityContext ownedTenant(long app,long tenant) {
        query.set(new ExchangeQuery(QUERY_ID, app, "test_bi_query", MetadataScope.TENANT, tenant, QUERY_VERSION_ID, true, NOW, NOW, 3L));
        dataSource.set(new ExchangeDataSource(DATA_SOURCE_ID, app, "reporting", MetadataScope.TENANT, tenant, DATA_SOURCE_VERSION_ID, true, NOW, NOW, 2L));grant.set(null);
        when(queries.findVersion(APP_ID, TENANT_ID, QUERY_VERSION_ID)).thenReturn(Optional.empty());
        when(queries.findAppSharedVersion(app,QUERY_VERSION_ID)).thenReturn(Optional.empty());
        when(queries.findAppShared(app,QUERY_ID)).thenReturn(Optional.empty());
        when(queries.findVersion(app,tenant,QUERY_VERSION_ID)).thenAnswer(call -> Optional.ofNullable(queryVersion.get()));
        when(queries.findForManagement(app,tenant,QUERY_ID)).thenAnswer(call -> Optional.ofNullable(query.get()));
        when(dataSources.findForAcquisition(app,DATA_SOURCE_ID)).thenReturn(Optional.empty());
        when(dataSources.findForManagement(app,tenant,DATA_SOURCE_ID)).thenAnswer(call -> Optional.ofNullable(dataSource.get()));
        when(dataSources.findVersion(app,tenant,DATA_SOURCE_VERSION_ID)).thenAnswer(call -> Optional.ofNullable(dataSourceVersion.get()));
        return scopedContext(app,tenant);
    }
    private static SecurityContext scopedContext(long app,long tenant) {
        return new SecurityContext(new TenantContext(tenant,"tenant-"+tenant,"INTERNAL","Tenant",0),new AppContext(app,"app-"+app,"App",0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER,701L,"Viewer","INTERNAL"),Set.of(),Set.of(),
                List.of(new SecurityDataScope("record:record",DataScopeType.ALL,null)),"trace");
    }

    private static ExchangeQueryVersion publishedQueryVersion(
            ExchangeDataSourceVersion source,
            String outputSchema
    ) {
        return publishedQueryVersion(source, outputSchema, "record:record");
    }

    private static ExchangeQueryVersion publishedQueryVersion(
            ExchangeDataSourceVersion source,
            String outputSchema,
            String resourceCode
    ) {
        return publishedQueryVersion(source, outputSchema, resourceCode, QueryDataScope.TENANT);
    }

    private static ExchangeQueryVersion publishedQueryVersion(
            ExchangeDataSourceVersion source, String outputSchema, String resourceCode, QueryDataScope dataScope
    ) {
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract(
                resourceCode, 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of("reporting.record_fact"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(source), Set.of(), "first-phase-v1"
        );
        return ExchangeQueryVersion.draft(
                QUERY_VERSION_ID, QUERY_ID, 1, ExchangeConfigSource.ONLINE,
                "select 7 as value from reporting.record_fact where tenant_id = :__tenantId",
                dataScope, DATA_SOURCE_ID, DATA_SOURCE_VERSION_ID,
                source.contentDigest(), dataScope == QueryDataScope.TENANT ? contract : null, "{\"type\":\"object\"}", outputSchema,
                10_000, 30, 701L, NOW
        ).submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2));
    }

    private static String outputSchema(boolean sensitive) {
        return "[{\"name\":\"value\",\"type\":\"integer\",\"sensitive\":" + sensitive + "}]";
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-41", "INTERNAL", "Tenant 41", 1L),
                new AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Viewer", "INTERNAL"),
                Set.of(), Set.of(),
                List.of(new SecurityDataScope("record:record", DataScopeType.ALL, null)),
                "11111111111111111111111111111111"
        );
    }

    private static Map<String, Object> row(String key, Object value) {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put(key, value);
        return row;
    }
}
