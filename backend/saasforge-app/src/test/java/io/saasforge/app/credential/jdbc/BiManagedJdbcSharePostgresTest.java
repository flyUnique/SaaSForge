package io.saasforge.app.credential.jdbc;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.sharelink.application.RevokeResourceShareLinkCommand;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The platform and the credential-protected data source use separate owned PostgreSQL instances. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.sandbox.enabled=false",
        "saasforge.scheduled-task.xxl-job.enabled=false", "saasforge.apollo.enabled=false",
        "saasforge.file.storage.endpoint=http://127.0.0.1:1",
        "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=bi-managed-jdbc-fixture",
        "saasforge.bootstrap.admin.username=admin", "saasforge.bootstrap.admin.password=Local-BI-Share-Fixture-Only",
        "saasforge.verification.code-secret=fixture-bi-managed-jdbc-verification"
})
class BiManagedJdbcSharePostgresTest {
    private static final long APP = 801;
    private static final long OTHER_APP = 802;
    private static final long TENANT = 901;
    private static final long AUTHOR_TENANT = 1;
    private static final long ISSUER = 71001;
    private static final long ISSUER_ROLE = 71002;
    private static final String DASHBOARD = "JDBC_SHARE_DASHBOARD";
    private static final String READER = "bi_share_reader";
    private static final String READER_PASSWORD = "local-bi-reader-fixture";
    private static final String TABLE = "public.bi_share_fact";
    private static final String CREATE_LINK = "/api/v1/bi/dashboards/{code}/share-links";
    private static final String PUBLIC_QUERY = "/api/v1/public/share-links/{token}/bi-dashboard/query";

    @Container static final PostgreSQLContainer PLATFORM = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer EXTERNAL = new PostgreSQLContainer("postgres:18-alpine")
            .withCommand("postgres", "-c", "log_connections=all", "-c", "log_statement=all",
                    "-c", "log_line_prefix=%u@%d ");

    @Autowired private WebApplicationContext web;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private AppContextResolver apps;
    @Autowired private IamAuthenticationService authentication;
    @Autowired private RefreshSessionService sessions;
    @Autowired private AuthTokenService tokens;
    @Autowired private CredentialManagementService credentials;
    @Autowired private DataSourceApplicationService sources;
    @Autowired private DataSourceConfigurationRevisionService revisions;
    @Autowired private ExchangeApprovalService approvals;
    @Autowired private ExchangeQueryApplicationService queries;
    @Autowired private BiDatasetApplicationService datasets;
    @Autowired private BiSemanticApplicationService semantics;
    @Autowired private BiChartApplicationService charts;
    @Autowired private BiDashboardApplicationService dashboards;
    @Autowired private ResourceShareLinkApplicationService links;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PLATFORM::getJdbcUrl);
        registry.add("spring.datasource.username", PLATFORM::getUsername);
        registry.add("spring.datasource.password", PLATFORM::getPassword);
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Test
    void nativeShareUsesItsOriginalAppTenantAndScopeAndBlocksInvalidAuthorityBeforeJdbc() throws Exception {
        seedExternalFacts();
        seedIssuer();
        var adminId = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var author = session(adminId, APP, AUTHOR_TENANT);
        var source = publishSource(author);
        var otherSource = publishSource(session(adminId, OTHER_APP, AUTHOR_TENANT));
        var queryVersionId = publishQuery(author, source);
        var dashboard = publishDashboard(author, queryVersionId);
        var sameOwnerVersion = publishSourceVersion(author, source.dataSourceId(), source.credential());
        assertSameMaterialAndTarget(source, sameOwnerVersion);
        var issuer = session(ISSUER, APP, TENANT);
        assertThat(issuer.isSuperAdmin()).isFalse();
        var mvc = MockMvcBuilders.webAppContextSetup(web).build();

        var create = createShare(mvc, issuer, dashboard);
        long shareId = create.path("shareLinkId").asLong();
        String token = create.path("shareToken").asText();
        assertThat(shareId).isPositive();
        assertThat(token).isNotBlank();
        var original = jdbc.queryForMap("""
                select app_id, tenant_id, created_by, resource_version_id, extension_payload::text
                from resource_share_link where id=?
                """, shareId);
        assertThat(original).containsEntry("app_id", APP).containsEntry("tenant_id", TENANT)
                .containsEntry("created_by", ISSUER).containsEntry("resource_version_id", dashboard.versionId());
        var authority = json.readTree((String) original.get("extension_payload"));
        assertThat(authority.path("issuerId").asText()).isEqualTo(Long.toString(ISSUER));
        assertThat(authority.path("queries")).hasSize(1);
        var queryAuthority = authority.path("queries").get(0);
        assertThat(queryAuthority.path("queryVersionId").asLong()).isEqualTo(queryVersionId);
        assertThat(queryAuthority.path("issuerScopeFingerprint").asText()).hasSize(64);
        assertThat(queryAuthority.path("dataScopes")).hasSize(1);
        var scope = queryAuthority.path("dataScopes").get(0);
        assertThat(scope.path("scopeType").asText()).isEqualTo("ALL");
        assertThat(scope.path("resourceCode").asText()).isEqualTo("data-exchange:query");

        var beforeFirstQuery = dispatchAudits();
        long statementsBefore = readerQueries();
        assertQuerySucceeded(queryShare(mvc, token), dashboard);
        assertThat(readerQueries()).isGreaterThan(statementsBefore);
        assertThat(externalWire()).anySatisfy(line -> assertThat(line).contains("connection received:"))
                .anySatisfy(line -> assertThat(line).contains("connection authorized:"));

        String execution = "bi-share:" + shareId + ":query:" + queryVersionId;
        var admitted = dispatchSnapshot();
        assertDispatchAppended(beforeFirstQuery, admitted, execution, source);
        issueLink(mvc, session(ISSUER, OTHER_APP, TENANT), dashboard).andExpect(status().isNotFound());
        assertThat(jdbc.update("update sys_role set status='DISABLED' where id=?", ISSUER_ROLE)).isOne();
        queryShare(mvc, token).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BI_SHARE_UNAVAILABLE"));
        assertThat(jdbc.update("update sys_role set status='ACTIVE' where id=?", ISSUER_ROLE)).isOne();
        assertThat(jdbc.update("delete from sys_role_data_scope where id=71007")).isOne();
        queryShare(mvc, token).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BI_SHARE_UNAVAILABLE"));
        grantIssuerDataScope();
        assertNoDispatchSince(admitted, "cross-App issuance, issuer and data scope denial");

        // Each binding is valid for its own revision. Only the slot under test is changed.
        replaceBinding(source, sameOwnerVersion.bindingId());
        assertQueryDenied(queryShare(mvc, token));
        assertNoDispatchSince(admitted, "same-owner wrong revision binding");
        replaceBinding(source, otherSource.bindingId());
        assertQueryDenied(queryShare(mvc, token));
        assertNoDispatchSince(admitted, "cross-App wrong binding");
        replaceBinding(source, source.bindingId());

        assertQuerySucceeded(queryShare(mvc, token), dashboard);
        var beforeLinkRevocation = dispatchSnapshot();
        assertDispatchAppended(admitted.audit(), beforeLinkRevocation, execution, source);
        var root = source.credential();
        assertThat(credentials.get(author, root.scope(), root.id()).status()).isEqualTo(CredentialStatus.ACTIVE);
        links.revoke(issuer, new RevokeResourceShareLinkCommand(shareId, create.path("versionNo").asLong()));
        queryShare(mvc, token).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHARE_LINK_UNAVAILABLE"));
        assertNoDispatchSince(beforeLinkRevocation, "revoked share with active credential");
        assertThat(jdbc.queryForMap("select status, revoked_by from resource_share_link where id=?", shareId))
                .containsEntry("status", "REVOKED").containsEntry("revoked_by", ISSUER);
        assertThat(jdbc.queryForMap("""
                select app_id, tenant_id, created_by, resource_version_id, extension_payload::text
                from resource_share_link where id=?
                """, shareId)).isEqualTo(original);

        var secondShare = createShare(mvc, issuer, dashboard);
        long secondShareId = secondShare.path("shareLinkId").asLong();
        assertThat(secondShareId).isPositive().isNotEqualTo(shareId);
        String secondToken = secondShare.path("shareToken").asText();
        assertQuerySucceeded(queryShare(mvc, secondToken), dashboard);
        var beforeCredentialRevocation = dispatchSnapshot();
        assertDispatchAppended(beforeLinkRevocation.audit(), beforeCredentialRevocation,
                "bi-share:" + secondShareId + ":query:" + queryVersionId, source);
        var disabled = credentials.changeStatus(author, root.scope(), root.id(), root.versionNo(), CredentialStatus.DISABLED);
        assertQueryDenied(queryShare(mvc, secondToken));
        assertNoDispatchSince(beforeCredentialRevocation, "disabled credential");
        credentials.changeStatus(author, root.scope(), root.id(), disabled.versionNo(), CredentialStatus.REVOKED);
        assertQueryDenied(queryShare(mvc, secondToken));
        assertNoDispatchSince(beforeCredentialRevocation, "revoked credential");
        assertThat(jdbc.queryForObject("select status from resource_share_link where id=?", String.class, secondShareId))
                .isEqualTo("ACTIVE");
    }

    private void seedExternalFacts() throws Exception {
        try (var connection = DriverManager.getConnection(EXTERNAL.getJdbcUrl(), EXTERNAL.getUsername(), EXTERNAL.getPassword());
             var sql = connection.createStatement()) {
            sql.execute("create role " + READER + " login password '" + READER_PASSWORD + "'");
            sql.execute("create table " + TABLE + " (tenant_id bigint, source_app_id bigint, amount numeric)");
            sql.execute("insert into " + TABLE + " values (901,801,15),(901,801,22),(1,801,1000),(901,802,2000),(901,1,4000)");
            sql.execute("grant select on " + TABLE + " to " + READER);
        }
    }

    private void seedIssuer() throws Exception {
        for (long app : new long[] {APP, OTHER_APP}) {
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), app, TENANT);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(?,?,?,'ACTIVE',now(),now(),now()),(?,?,?,'ACTIVE',now(),now(),now())
                    """, 72000 + app, TENANT, app, 74000 + app, AUTHOR_TENANT, app);
            jdbc.update("""
                    insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,
                        allowed_origins,config_payload,created_at,updated_at,version)
                    values(?,?,?,'BI share fixture','ADMIN_WEB','ACTIVE','[]','{}',now(),now(),0)
                    """, 73000 + app, app, client(app));
        }
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,
                    created_execution_reference,updated_by_type,updated_execution_reference)
                values(?,'INTERNAL','managed-jdbc-share-issuer','Share issuer','ACTIVE',now(),now(),
                    'SYSTEM','test:managed-jdbc-share','SYSTEM','test:managed-jdbc-share')
                """, ISSUER);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(71003,?,?,'ACTIVE',now(),now())
                """, ISSUER, TENANT);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(?,?,'BI_JDBC_SHARE_VIEWER','BI JDBC share viewer','INTERNAL','ACTIVE',now(),now())
                """, ISSUER_ROLE, TENANT);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(71004,?,?,?,now())", TENANT, ISSUER, ISSUER_ROLE);
        assertThat(jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select 71005,?,?,id,now() from sys_permission
                where permission_code='bi:dashboard:view' and metadata_scope='GLOBAL'
                """, TENANT, ISSUER_ROLE)).isOne();
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(71006,?,'data-exchange:query','ALL',now(),now())
                """, TENANT);
        grantIssuerDataScope();
    }

    private void grantIssuerDataScope() {
        assertThat(jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                values(71007,?,?,71006,now())
                """, TENANT, ISSUER_ROLE)).isOne();
    }

    private Source publishSource(SecurityContext author) {
        var root = credentials.create(author, new CreateCredentialCommand(CredentialScope.app(author.appId()),
                "bi-share-jdbc", "BI share JDBC", new CredentialMaterial.UsernamePassword(READER, READER_PASSWORD), null));
        var parent = sources.create(author, new DataSourceApplicationService.CreateDataSourceCommand("bi-share-source", MetadataScope.APP));
        sources.grantPlatformDataSource(author, parent.dataSourceId(), author.tenantId());
        sources.grantPlatformDataSource(author, parent.dataSourceId(), TENANT);
        return publishSourceVersion(author, parent.dataSourceId(), root);
    }

    private Source publishSourceVersion(SecurityContext author, long dataSourceId, CredentialRecord root) {
        String connection = json.writeValueAsString(Map.of("host", EXTERNAL.getHost(), "port", EXTERNAL.getMappedPort(5432),
                "database", EXTERNAL.getDatabaseName(), "sslMode", "DISABLE"));
        var version = sources.createDraft(author, dataSourceId, new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.MANAGED, null, null, connection,
                "{\"schemas\":[\"public\"],\"tables\":[\"public.bi_share_fact\"]}", TenantIsolationMode.SQL_GUARD), root.id());
        approvals.submit(author, ExchangeResourceType.DATA_SOURCE, version.versionId());
        approvals.approve(author, ExchangeResourceType.DATA_SOURCE, version.versionId());
        Long revision = revisions.capture(author, version.versionId());
        long binding = jdbc.queryForObject("""
                select binding_id from exchange_jdbc_credential_revision where app_id=? and config_revision_id=?
                """, Long.class, author.appId(), revision);
        return new Source(author.appId(), dataSourceId, version.versionId(), revision, binding, root);
    }

    private void assertSameMaterialAndTarget(Source original, Source replacement) {
        assertThat(replacement.versionId()).isNotEqualTo(original.versionId());
        assertThat(replacement.revisionId()).isNotEqualTo(original.revisionId());
        assertThat(replacement.bindingId()).isNotEqualTo(original.bindingId());
        assertThat(jdbc.queryForList("""
                select distinct owner_scope, app_id, consumer_app_id, credential_id, target_kind, target_identity,
                    fixed_material_version, status
                from credential_binding where id in (?,?)
                """, original.bindingId(), replacement.bindingId())).singleElement().satisfies(facts -> assertThat(facts)
                .containsEntry("owner_scope", "APP").containsEntry("app_id", APP).containsEntry("consumer_app_id", APP)
                .containsEntry("credential_id", original.credential().id()).containsEntry("target_kind", "JDBC")
                .containsEntry("fixed_material_version", 1L).containsEntry("status", "ACTIVE"));
        for (var source : List.of(original, replacement)) {
            assertThat(jdbc.queryForMap("""
                    select consumer_id, consumer_policy_revision from credential_binding where id=?
                    """, source.bindingId())).containsEntry("consumer_id", source.revisionId())
                    .containsEntry("consumer_policy_revision", source.revisionId());
        }
    }

    private long publishQuery(SecurityContext author, Source source) {
        var parent = queries.create(author, new ExchangeQueryApplicationService.CreateQueryCommand("bi-share-query", MetadataScope.APP));
        var version = queries.createDraft(author, parent.queryId(), new ExchangeQueryApplicationService.CreateQueryDraft("""
                select f.amount as amount from public.bi_share_fact f
                where f.tenant_id=:__tenantId and f.source_app_id=:__appId and :__allScope=true
                """, QueryDataScope.TENANT, source.versionId(), "{\"type\":\"object\",\"properties\":{}}",
                "[{\"name\":\"amount\",\"type\":\"number\"}]", 100, 10,
                new ExchangeQueryApplicationService.SecurityScopeContractDefinition("data-exchange:query", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of(TABLE),
                        Set.of(), "first-phase-v1", null), source.revisionId()));
        approvals.submit(author, ExchangeResourceType.QUERY, version.versionId());
        approvals.approve(author, ExchangeResourceType.QUERY, version.versionId());
        return version.versionId();
    }

    private BiDashboardVersion publishDashboard(SecurityContext author, long queryVersionId) {
        var dataset = datasets.create(author, new BiDatasetApplicationService.CreateDatasetCommand(
                "JDBC_SHARE_DATASET", "JDBC share dataset", null, queryVersionId, List.of(), 100, 10, 60));
        var datasetDraft = dataset.draft();
        assertThat(datasets.validate(author, datasetDraft.versionId(), datasetDraft.versionNo()).valid()).isTrue();
        var validatedDataset = datasets.getVersion(author, datasetDraft.versionId());
        long datasetId = datasetDraft.datasetId();
        datasets.publish(author, validatedDataset.versionId(), validatedDataset.versionNo(), datasets.get(author, datasetId).versionNo());
        datasets.enable(author, datasetId, datasets.get(author, datasetId).versionNo());

        var metric = semantics.createMetric(author, new BiSemanticApplicationService.CreateMetricCommand("TOTAL", "Total", null,
                datasetId, "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO));
        var metricDraft = metric.draft();
        assertThat(semantics.validateMetric(author, metricDraft.versionId(), metricDraft.versionNo()).valid()).isTrue();
        var validatedMetric = semantics.getMetricVersion(author, metricDraft.versionId());
        long metricId = metricDraft.metricId();
        semantics.publishMetric(author, validatedMetric.versionId(), validatedMetric.versionNo(), semantics.getMetric(author, metricId).versionNo());
        semantics.enableMetric(author, metricId, semantics.getMetric(author, metricId).versionNo());

        var chart = charts.create(author, new BiChartApplicationService.CreateCommand("JDBC_SHARE_CHART", "JDBC share chart", null,
                validatedDataset.versionId(), BiChartType.KPI, List.of(),
                List.of(new BiChartApplicationService.MetricBindingCommand(validatedMetric.versionId(), BiChartMetricRole.VALUE)),
                null, null, BiChartStyle.defaults()));
        var chartDraft = chart.draft();
        assertThat(charts.validate(author, new BiChartApplicationService.ValidateCommand(chartDraft.versionId(), chartDraft.versionNo())).valid()).isTrue();
        var validatedChart = charts.getVersion(author, chartDraft.versionId());
        long chartId = chartDraft.chartId();
        var publishedChart = charts.publish(author, new BiChartApplicationService.PublishCommand(
                validatedChart.versionId(), validatedChart.versionNo(), charts.get(author, chartId).versionNo()));
        charts.enable(author, chartId, charts.get(author, chartId).versionNo());

        var dashboard = dashboards.create(author, new BiDashboardApplicationService.CreateCommand(DASHBOARD, "JDBC share", null,
                "JDBC share", null, null, null, DashboardLayout.standard(),
                List.of(new BiDashboardWidget("total", publishedChart.versionId(), 0, 0, 6, 4, 2, 2, null, true, null)),
                List.of(), List.of()));
        var draft = dashboard.draft();
        assertThat(dashboards.validate(author, new BiDashboardApplicationService.ValidateCommand(draft.versionId(), draft.versionNo())).valid()).isTrue();
        var validated = dashboards.getVersion(author, draft.versionId());
        long dashboardId = draft.dashboardId();
        var published = dashboards.publish(author, new BiDashboardApplicationService.PublishCommand(
                validated.versionId(), validated.versionNo(), dashboards.get(author, dashboardId).versionNo()));
        dashboards.enable(author, dashboardId, dashboards.get(author, dashboardId).versionNo());
        return published;
    }

    private SecurityContext session(long user, long app, long tenant) {
        var context = authentication.createSecurityContext(user, tenant, apps.requireAppContext(app));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                client(app), SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private static String client(long app) {
        return "bi-share-fixture-" + app;
    }

    private JsonNode createShare(MockMvc mvc, SecurityContext issuer, BiDashboardVersion dashboard) throws Exception {
        return json.readTree(issueLink(mvc, issuer, dashboard).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private ResultActions issueLink(MockMvc mvc, SecurityContext issuer, BiDashboardVersion dashboard) throws Exception {
        return mvc.perform(post(CREATE_LINK, DASHBOARD).header("Authorization", "Bearer " + tokens.issueToken(issuer).accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("expectedRevision", dashboard.revisionNo(),
                        "expiresAt", Instant.now().plusSeconds(600).toString()))));
    }

    private static ResultActions queryShare(MockMvc mvc, String token) throws Exception {
        return mvc.perform(post(PUBLIC_QUERY, token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"widgetKeys\":[\"total\"],\"forceRefresh\":true}"));
    }

    private static void assertQuerySucceeded(ResultActions result, BiDashboardVersion dashboard) throws Exception {
        result.andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.dashboardVersionId").value(dashboard.versionId().toString()))
                .andExpect(jsonPath("$.data.widgets[0].widgetKey").value("total"))
                .andExpect(jsonPath("$.data.widgets[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.widgets[0].data.metrics.TOTAL").value(37));
    }

    private void assertQueryDenied(ResultActions result) throws Exception {
        JsonNode body = json.readTree(result.andReturn().getResponse().getContentAsString());
        if (body.path("success").asBoolean()) {
            assertThat(body.path("data").path("widgets").get(0).path("status").asText()).isEqualTo("ERROR");
        } else {
            assertThat(body.path("code").asText()).isEqualTo("BI_SHARE_UNAVAILABLE");
        }
    }

    private void replaceBinding(Source source, long bindingId) {
        assertThat(jdbc.update("""
                update exchange_jdbc_credential_revision set binding_id=? where app_id=? and config_revision_id=?
                """, bindingId, source.appId(), source.revisionId())).isOne();
    }

    private List<Map<String, Object>> dispatchAudits() {
        return jdbc.queryForList("""
                select * from credential_use_log
                where consumer_type='EXCHANGE_JDBC' and admission_phase='DISPATCH_ADMITTED' order by id
                """);
    }

    private DispatchSnapshot dispatchSnapshot() {
        return new DispatchSnapshot(dispatchAudits(), externalWire());
    }

    private void assertNoDispatchSince(DispatchSnapshot before, String reason) {
        var after = dispatchSnapshot();
        assertThat(after.wire()).as("%s external PostgreSQL wire", reason).isEqualTo(before.wire());
        assertThat(after.audit()).as("%s JDBC dispatch audit", reason).isEqualTo(before.audit());
    }

    private static void assertDispatchAppended(List<Map<String, Object>> before, DispatchSnapshot after,
            String execution, Source source) {
        assertThat(after.audit()).hasSizeGreaterThan(before.size());
        assertThat(after.audit().subList(0, before.size())).isEqualTo(before);
        assertThat(after.audit().subList(before.size(), after.audit().size())).allSatisfy(audit -> assertThat(audit)
                .containsEntry("source_app_id", APP).containsEntry("execution_tenant_id", TENANT)
                .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                .containsEntry("binding_id", source.bindingId()).containsEntry("consumer_id", source.revisionId())
                .containsEntry("credential_id", source.credential().id()).containsEntry("material_version", 1L)
                .containsEntry("consumer_type", "EXCHANGE_JDBC").containsEntry("execution_scope", "APP")
                .containsEntry("execution_reference", execution).containsEntry("owner_scope", "APP")
                .containsEntry("app_id", APP).containsEntry("tenant_id", null)
                .containsEntry("consumer_owner_scope", "APP").containsEntry("consumer_app_id", APP)
                .containsEntry("consumer_tenant_id", null));
    }

    private static long readerQueries() {
        return externalWire().stream().filter(line -> line.contains(TABLE) && line.contains("select")).count();
    }

    private static List<String> externalWire() {
        String reader = READER + "@" + EXTERNAL.getDatabaseName() + " ";
        return EXTERNAL.getLogs().lines()
                .filter(line -> line.contains("connection received:") || line.startsWith(reader))
                .filter(line -> !line.contains("disconnection:"))
                .toList();
    }

    private record DispatchSnapshot(List<Map<String, Object>> audit, List<String> wire) {
    }

    private record Source(long appId, long dataSourceId, long versionId, long revisionId, long bindingId, CredentialRecord credential) {
    }
}
