package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.bi.share.IamBiShareIssuerContextAdapter;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiQueryShareAuthority;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.sharelink.application.CreateResourceShareLinkCommand;
import io.saasforge.sharelink.application.CreatedResourceShareLink;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.sharelink.application.RevokeResourceShareLinkCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual migrated IAM/share storage; the bounded native graph and SQL authority are controlled ports. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"})
@Import(BiApplicationContextSmokeTest.StorageTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
class BiShareIssuerPostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final long USER = 71001L;
    private static final String QUERY_DIGEST = "a".repeat(64);
    private static final QuerySecurityScopeContract CONTRACT = new QuerySecurityScopeContract("data-exchange:query", 1,
            QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL, DataScopeType.DEPARTMENT),
            List.of("public.test_fact"), "b".repeat(64), Set.of(), "first-phase-v1");
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IamAuthenticationService authentication;
    @Autowired private AppContextResolver apps;
    @Autowired private ResourceShareLinkApplicationService links;
    private BiDashboardShareAuthorityService authority;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @BeforeEach
    void fixture() throws Exception {
        for (long app : new long[] {801, 802}) for (long tenant : new long[] {901, 902}) {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), app, tenant);
            jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) "
                    + "values(?,?,?,'ACTIVE',now(),now(),now()) on conflict(tenant_id,app_id) do nothing", app * 10000 + tenant, tenant, app);
        }
        jdbc.update("insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,"
                + "created_execution_reference,updated_by_type,updated_execution_reference) values(?,'INTERNAL','share-issuer',"
                + "'Share issuer','ACTIVE',now(),now(),'SYSTEM','test:bi-share','SYSTEM','test:bi-share') on conflict(id) do nothing", USER);
        for (long tenant : new long[] {901, 902}) {
            long role = 80000 + tenant;
            jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) "
                    + "values(?,?,?,'ACTIVE',now(),now()) on conflict(user_id,tenant_id) do nothing", 81000 + tenant, USER, tenant);
            jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) "
                    + "values(?,?,'SHARE_VIEWER','Share viewer','INTERNAL','ACTIVE',now(),now()) on conflict(id) do nothing", role, tenant);
            jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,?,?,now()) "
                    + "on conflict(tenant_id,user_id,role_id) do nothing", 82000 + tenant, tenant, USER, role);
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) "
                    + "select ?,?,?,id,now() from sys_permission where permission_code='bi:dashboard:view' and metadata_scope='GLOBAL' "
                    + "on conflict(tenant_id,role_id,permission_id) do nothing", 83000 + tenant, tenant, role);
            jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) "
                    + "values(?,?,'data-exchange:query','ALL',now(),now()) on conflict(id) do nothing", 84000 + tenant, tenant);
            jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values(?,?,?,?,now()) "
                    + "on conflict(tenant_id,role_id,data_scope_id) do nothing", 85000 + tenant, tenant, role, 84000 + tenant);
        }
        var dashboards = mock(PublishedDashboardQueryService.class);
        var charts = mock(BiChartRepository.class);
        var datasets = mock(BiDatasetRepository.class);
        when(dashboards.getPublished(any(), eq("SHARE_TEST"))).thenAnswer(invocation -> definition());
        when(charts.findPinnedAggregate(any(), eq(500L))).thenAnswer(invocation -> Optional.of(chart(invocation.getArgument(0))));
        when(datasets.findPinnedAggregate(any(), eq(200L))).thenAnswer(invocation -> Optional.of(dataset(invocation.getArgument(0))));
        authority = new BiDashboardShareAuthorityService(dashboards, charts, datasets, (issuer, version) -> {
            var scopes = CanonicalDataScopeSet.resolve(issuer, CONTRACT);
            return new BiQueryShareAuthority(version, QUERY_DIGEST, CONTRACT.contentDigest(), scopes.fingerprint(),
                    scopes.grants().stream().map(grant -> new SecurityDataScope(scopes.resourceCode(), grant.scopeType(), grant.bindingId())).toList(),
                    Set.of(), Set.copyOf(scopes.orgIds()), Set.copyOf(scopes.positionIds()));
        }, new IamBiShareIssuerContextAdapter(authentication, apps), Clock.systemUTC());
    }

    @Test
    void persistedLinksKeepTwoAppsAndTenantsSeparateAndRetainTheirOriginalAuthorityHistory() {
        for (long app : new long[] {801, 802}) for (long tenant : new long[] {901, 902}) {
            var created = create(app, tenant);
            var resolved = authorize(created);
            assertThat(resolved.appId()).isEqualTo(app);
            assertThat(resolved.tenantId()).isEqualTo(tenant);
            assertThat(resolved.actor().actorType()).isEqualTo(PrincipalType.GRANT);
            assertThat(resolved.actor().actorId()).isEqualTo(created.shareLinkId()).isNotEqualTo(USER);
            var original = jdbc.queryForObject("select extension_payload::text from resource_share_link where id=?", String.class, created.shareLinkId());
            jdbc.update("update sys_user_tenant set status='DISABLED' where user_id=? and tenant_id=?", USER, tenant);
            assertThatThrownBy(() -> authorize(created)).hasMessageContaining("分享已失效");
            jdbc.update("update sys_user_tenant set status='ACTIVE' where user_id=? and tenant_id=?", USER, tenant);
            assertThat(authorize(created).appId()).isEqualTo(app);
            assertThat(jdbc.queryForObject("select extension_payload::text from resource_share_link where id=?", String.class,
                    created.shareLinkId())).isEqualTo(original);
        }
    }

    @Test
    void currentPermissionsScopeAppEnablementAndNativeTokenRevocationBeatTheSavedSnapshot() {
        var created = create(801, 901);
        var issuer = issuer(801, 901);
        String payload = jdbc.queryForObject("select extension_payload::text from resource_share_link where id=?", String.class, created.shareLinkId());
        jdbc.update("update sys_role set status='DISABLED' where id=80901");
        assertThatThrownBy(() -> authorize(created)).hasMessageContaining("分享已失效");
        jdbc.update("update sys_role set status='ACTIVE' where id=80901");
        jdbc.update("update sys_data_scope set scope_type='DEPARTMENT' where id=84901");
        assertThatThrownBy(() -> authorize(created)).hasMessageContaining("分享已失效");
        jdbc.update("update sys_data_scope set scope_type='ALL' where id=84901");
        jdbc.update("update sys_tenant_app set status='DISABLED',disabled_at=now() where app_id=801 and tenant_id=901");
        assertThatThrownBy(() -> authorize(created)).hasMessageContaining("分享已失效");
        jdbc.update("update sys_tenant_app set status='ACTIVE',disabled_at=null where app_id=801 and tenant_id=901");
        jdbc.update("update sys_app set status='DISABLED' where id=801");
        assertThatThrownBy(() -> authorize(created)).hasMessageContaining("分享已失效");
        jdbc.update("update sys_app set status='ACTIVE' where id=801");
        assertThat(authorize(created).actor().actorType()).isEqualTo(PrincipalType.GRANT);
        links.revoke(issuer, new RevokeResourceShareLinkCommand(created.shareLinkId(), created.versionNo()));
        assertThatThrownBy(() -> authorize(created)).hasMessageContaining("Share link is unavailable");
        assertThat(jdbc.queryForObject("select extension_payload::text from resource_share_link where id=?", String.class,
                created.shareLinkId())).isEqualTo(payload);
    }

    private CreatedResourceShareLink create(long app, long tenant) {
        var issuer = issuer(app, tenant);
        var prepared = authority.prepare(issuer, "SHARE_TEST", 1);
        return links.create(issuer, new CreateResourceShareLinkCommand("BI_DASHBOARD_VIEW", "BI_DASHBOARD", "SHARE_TEST",
                100L, 1, Instant.now().plusSeconds(600), prepared.payload()));
    }

    private SecurityContext issuer(long app, long tenant) {
        return authentication.createSecurityContext(USER, tenant, apps.requireAppContext(app));
    }

    private SecurityContext authorize(CreatedResourceShareLink created) {
        var share = links.resolve(created.shareToken(), "BI_DASHBOARD_VIEW", "BI_DASHBOARD");
        return authority.authorize(new BiDashboardShareAuthorityService.ShareReference(share.shareLinkId(), share.appId(),
                share.appCode(), share.tenantId(), share.createdBy(), share.resourceCode(), share.resourceVersionId(),
                share.resourceRevision(), share.expiresAt(), share.extensionPayload()));
    }

    private static BiDashboardDefinitionView definition() {
        return new BiDashboardDefinitionView(10L, "SHARE_TEST", "Test", 100L, 1, "Test", false, 0, 12, 32, 8,
                List.of(new BiDashboardWidget("sales", 500L, 0, 0, 6, 4, 2, 2, null, true, null)), List.of(), List.of(), Map.of());
    }

    private static BiChartVersion chart(Long app) {
        var now = Instant.now().minusSeconds(5);
        var draft = BiChartVersion.draft(500L, app, 50L, 1, 200L, BiChartType.BAR,
                List.of(new BiChartDimensionBinding(300L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(400L, BiChartMetricRole.VALUE, 0)), null, null, BiChartStyle.defaults(), USER, now);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), now), USER, now).publish(USER, now);
    }

    private static BiDatasetVersion dataset(Long app) {
        var now = Instant.now().minusSeconds(5);
        var query = new BiPublishedQuery(1100L, "share_query", 1200L, 1, QUERY_DIGEST, 1300L, 1400L,
                "c".repeat(64), "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"amount\",\"type\":\"number\"}]",
                100, 10, "data-exchange:query", BiDataScopeEnforcement.SQL_GUARD, CONTRACT.contentDigest());
        var draft = BiDatasetVersion.draft(200L, app, 20L, 1, query, List.of(), 100, 10, 60, USER, now);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), now), USER, now).publish(USER, now);
    }
}
