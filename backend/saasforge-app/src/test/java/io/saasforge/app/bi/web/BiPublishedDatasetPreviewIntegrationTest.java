package io.saasforge.app.bi.web;

import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.dataexchange.web.DataSourceController;
import io.saasforge.app.dataexchange.web.ExchangeQueryController;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.dataset.PublishedQueryCatalogService;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real native authoring, PostgreSQL execution and HTTP JSON; Bearer authentication is covered by BiManagementWebMvcTest. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BiPublishedDatasetPreviewIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ApplicationContext application;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private DataSourceApplicationService sources;
    @Autowired private ExchangeQueryApplicationService queries;
    @Autowired private ExchangeApprovalService approvals;
    @Autowired private BiDatasetApplicationService datasets;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clear();
    }

    @Test
    void publishedPreviewExecutesExactHistoricalPinAndKeepsNativeAppTenantGrantAndScopeChecks() throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, 41L);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, 42L);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 43L);
        SecurityContext author = context(1L, 41L, true, true, true);
        SecurityContext otherTenant = context(1L, 42L, true, true, true);
        var firstRow = queries.create(author, new ExchangeQueryApplicationService.CreateQueryCommand("preview_owned_row", MetadataScope.TENANT));
        var secondRow = queries.create(otherTenant, new ExchangeQueryApplicationService.CreateQueryCommand("preview_owned_row", MetadataScope.TENANT));
        var source = sources.create(author, new DataSourceApplicationService.CreateDataSourceCommand("preview_source", MetadataScope.APP));
        var sourceVersion = sources.createDraft(author, source.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", null, "{}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.exchange_query\"]}", TenantIsolationMode.SQL_GUARD));
        approvals.submit(author, ExchangeResourceType.DATA_SOURCE, sourceVersion.versionId());
        approvals.approve(author, ExchangeResourceType.DATA_SOURCE, sourceVersion.versionId());
        sources.grantPlatformDataSource(author, source.dataSourceId(), 41L);
        sources.grantPlatformDataSource(otherTenant, source.dataSourceId(), 42L);
        var query = queries.create(author, new ExchangeQueryApplicationService.CreateQueryCommand("preview_query", MetadataScope.APP));
        var queryDefinition = new ExchangeQueryApplicationService.CreateQueryDraft(
                "select cast(q.id as varchar) as id, 9007199254740993.123456789012345678901234567890 as amount from public.exchange_query q where q.tenant_id=:__tenantId and :__allScope=true and q.app_id=:__appId and q.query_code='preview_owned_row'",
                QueryDataScope.TENANT, sourceVersion.versionId(), "{\"type\":\"object\",\"properties\":{}}",
                "[{\"name\":\"id\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"number\"}]", 100, 10,
                new ExchangeQueryApplicationService.SecurityScopeContractDefinition("data-exchange:query", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of("public.exchange_query"),
                        Set.of(), "first-phase-v1", null), null);
        var queryVersion = queries.createDraft(author, query.queryId(), queryDefinition);
        var privateQueryVersion = queries.createDraft(author, firstRow.queryId(), queryDefinition);
        approvals.submit(author, ExchangeResourceType.QUERY, queryVersion.versionId());
        approvals.approve(author, ExchangeResourceType.QUERY, queryVersion.versionId());
        var created = datasets.create(author, new BiDatasetApplicationService.CreateDatasetCommand(
                "PREVIEW_DATASET", "Preview dataset", null, queryVersion.versionId(), List.of(), 100, 10, 60));
        BiDatasetVersion first = publish(author, created.draft());
        datasets.enable(author, first.datasetId(), datasets.get(author, first.datasetId()).versionNo());

        var webMapper = WebJsonMapper.copyOf(mapper, new WebDateTimeProperties());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new BiDatasetController(
                        application.getBeanProvider(BiDatasetApplicationService.class),
                        application.getBeanProvider(PublishedQueryCatalogService.class),
                        application.getBeanProvider(PublishedBiReadService.class)),
                        application.getBean(DataSourceController.class), application.getBean(ExchangeQueryController.class))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(webMapper)).build();
        String url = "/api/v1/bi/published-dataset-versions/" + first.versionId() + "/preview";
        SecurityContextHolder.setContext(context(1L, 41L, false, true, true));
        var nativeResponse = mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].values.id.value").value(firstRow.queryId().toString()))
                .andExpect(jsonPath("$.data.rows[0].values.amount.value").value("9007199254740993.123456789012345678901234567890"))
                .andExpect(jsonPath("$.data.rows.length()").value(1)).andReturn().getResponse().getContentAsString();
        var nativeResult = webMapper.readValue(webMapper.readTree(nativeResponse).path("data").toString(), BiDatasetQueryResult.class);
        assertThat(nativeResult.rows().getFirst().values().get("amount").value())
                .isEqualTo(new java.math.BigDecimal("9007199254740993.123456789012345678901234567890"));
        // A tenant-owned authoring Query may use an explicitly granted App source without gaining its authoring rights.
        String privatePreview = "/api/v1/data-exchange/query-versions/" + privateQueryVersion.versionId();
        mvc.perform(post(privatePreview + "/validate")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true));
        mvc.perform(post(privatePreview + "/preview").contentType(MediaType.APPLICATION_JSON).content("{\"parameters\":{}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rows[0].id").value(firstRow.queryId().toString()));
        sources.create(author, new DataSourceApplicationService.CreateDataSourceCommand("preview_private_source", MetadataScope.TENANT));
        var pendingSourceVersion = sources.createDraft(author, source.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", null, "{}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.exchange_query\"]}", TenantIsolationMode.SQL_GUARD));
        approvals.submit(author, ExchangeResourceType.DATA_SOURCE, pendingSourceVersion.versionId());
        mvc.perform(get("/api/v1/data-exchange/data-sources?enabled=true&pageNo=1&pageSize=20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("2"))
                .andExpect(jsonPath("$.data.items[?(@.id=='" + source.dataSourceId() + "')].pendingReviewVersionId")
                        .value(contains(nullValue())));
        SecurityContextHolder.setContext(author);
        mvc.perform(get("/api/v1/data-exchange/data-sources?enabled=true&pageNo=1&pageSize=20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[?(@.id=='" + source.dataSourceId() + "')].pendingReviewVersionId")
                        .value(contains(pendingSourceVersion.versionId().toString())));
        SecurityContextHolder.setContext(context(1L, 42L, false, true, true));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].values.id.value").value(secondRow.queryId().toString()));

        BiDatasetVersion successor = publish(author, datasets.createDraft(author, first.datasetId()));
        assertThat(successor.versionId()).isNotEqualTo(first.versionId());
        assertThat(datasets.getVersion(author, first.versionId()).status()).isEqualTo(BiVersionStatus.ARCHIVED);
        SecurityContextHolder.setContext(context(1L, 41L, false, true, true));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].values.id.value").value(firstRow.queryId().toString()));
        // The separate authoring preview keeps its DRAFT-only contract.
        mvc.perform(post("/api/v1/bi/dataset-versions/" + successor.versionId() + "/preview")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BI_RESOURCE_NOT_FOUND"));
        SecurityContextHolder.setContext(context(1L, 41L, false, false, true));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("BI_PERMISSION_DENIED"));
        SecurityContextHolder.setContext(context(2L, 43L, false, true, true));
        mvc.perform(get("/api/v1/data-exchange/data-sources?enabled=true&pageNo=1&pageSize=20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("0"));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("BI_DEPENDENCY_UNAVAILABLE"));
        SecurityContextHolder.setContext(context(1L, 41L, false, true, false));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(jsonPath("$.success").value(false));
        sources.revokePlatformDataSource(author, source.dataSourceId(), 42L);
        SecurityContextHolder.setContext(context(1L, 42L, false, true, true));
        mvc.perform(get("/api/v1/data-exchange/data-sources?enabled=true&pageNo=1&pageSize=20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("0"));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(jsonPath("$.success").value(false));
        datasets.disable(author, first.datasetId(), datasets.get(author, first.datasetId()).versionNo());
        SecurityContextHolder.setContext(context(1L, 41L, false, true, true));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"viewerFilterValues\":{}}"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("BI_DEPENDENCY_UNAVAILABLE"));
    }

    private BiDatasetVersion publish(SecurityContext author, BiDatasetVersion draft) {
        assertThat(datasets.validate(author, draft.versionId(), draft.versionNo()).valid()).isTrue();
        BiDatasetVersion validated = datasets.getVersion(author, draft.versionId());
        return datasets.publish(author, validated.versionId(), validated.versionNo(),
                datasets.get(author, draft.datasetId()).versionNo());
    }

    private static SecurityContext context(long appId, long tenantId, boolean superAdmin, boolean write, boolean scope) {
        return new SecurityContext(new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant " + tenantId, 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new SecurityActor(PrincipalType.SYS_USER, 701L, "Preview tester", "INTERNAL"),
                superAdmin ? Set.of(SecurityRoles.SUPER_ADMIN) : Set.of(),
                write ? Set.of("bi:dataset:write", "data-exchange:query:preview", "data-exchange:query:read", "data-exchange:data-source:read") : Set.of("bi:dataset:read"),
                scope ? List.of(new SecurityDataScope("data-exchange:query", DataScopeType.ALL, null)) : List.of(),
                null, Set.of(), Set.of(), "published-preview-integration", AuthenticationMethod.BEARER);
    }
}
