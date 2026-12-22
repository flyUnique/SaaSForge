package io.saasforge.app.bi.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedQueryCatalogService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@WebMvcTest(
        controllers = {
                BiDatasetController.class,
                BiSemanticController.class,
                BiChartController.class,
                BiDashboardManagementController.class,
                BiDashboardViewerController.class,
                BiDashboardShareController.class
        },
        properties = {
                "saasforge.auth.token-secret=bi-management-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
abstract class AbstractBiWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    protected BiDatasetApplicationService datasetService;
    @MockitoBean
    protected PublishedQueryCatalogService queryCatalogService;
    @MockitoBean
    protected PublishedBiReadService publishedBiReadService;
    @MockitoBean
    protected BiSemanticApplicationService semanticService;
    @MockitoBean
    protected BiChartApplicationService chartService;
    @MockitoBean
    protected BiDashboardApplicationService dashboardService;
    @MockitoBean
    protected PublishedDashboardQueryService publishedDashboardQueryService;
    @MockitoBean
    protected BiCsvExportService csvExportService;
    @MockitoBean
    protected BiPngAuthorizationService pngAuthorizationService;
    @MockitoBean
    protected ResourceShareLinkApplicationService resourceShareLinkService;
    @MockitoBean
    protected io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService shareAuthority;

    protected String adminBearer(String... permissions) {
        return bearer(adminContext(Set.of(permissions)));
    }

    protected String channelBearer(String... permissions) {
        return bearer(context("CHANNEL", AuthenticationMethod.BEARER, Set.of(), Set.of(permissions)));
    }

    protected String superAdminBearer() {
        return bearer(context("CHANNEL", AuthenticationMethod.BEARER, Set.of(SecurityRoles.SUPER_ADMIN), Set.of()));
    }

    protected void stubApiKey(String... permissions) {
        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(context("ADMIN", AuthenticationMethod.API_KEY, Set.of(), Set.of(permissions)));
    }

    protected static SecurityContext adminContext(Set<String> permissions) {
        return context("ADMIN", AuthenticationMethod.BEARER, Set.of(), permissions);
    }

    private static SecurityContext context(
            String tenantType,
            AuthenticationMethod authMethod,
            Set<String> roles,
            Set<String> permissions
    ) {
        return new SecurityContext(
                new TenantContext(1L, "admin", tenantType, "Admin Tenant", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                roles,
                permissions,
                List.of(new SecurityDataScope("bi", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-bi-web",
                authMethod
        );
    }
}
