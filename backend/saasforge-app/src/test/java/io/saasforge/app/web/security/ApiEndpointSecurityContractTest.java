package io.saasforge.app.web.security;

import io.saasforge.app.openapi.OpenApiConfiguration;
import io.saasforge.app.web.security.ApiEndpointCatalog.Endpoint;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionCode;
import io.saasforge.security.PrincipalType;
import io.swagger.v3.oas.models.Operation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ApiEndpointSecurityContractTest {

    private static final Set<String> PUBLIC = Set.of(
            "GET /api/v1/auth/bootstrap",
            "GET /api/v1/auth/external/dingtalk/callback/{attemptCode}",
            "GET /api/v1/credential-oauth/authorizations/{attemptId}/complete",
            "GET /api/v1/credential-oauth/callback/{registrationId}",
            "GET /api/v1/credential-oauth/result",
            "GET /api/v1/im/provider-callbacks/{channelKey}",
            "GET /api/v1/public/share-links/{token}/bi-dashboard",
            "GET /api/v1/report-shares/{token}/regions/{regionKey}",
            "GET /api/v1/report-shares/{token}/slots/{slotKey}",
            "GET /api/v1/report-shares/{token}/viewer",
            "POST /api/v1/auth/external/dingtalk/exchange",
            "POST /api/v1/auth/external/dingtalk/start",
            "POST /api/v1/auth/login",
            "POST /api/v1/auth/login-verifications",
            "POST /api/v1/auth/logout",
            "POST /api/v1/auth/otp-login",
            "POST /api/v1/auth/refresh",
            "POST /api/v1/auth/tenant-selection",
            "POST /api/v1/credential-oauth/callback/{registrationId}",
            "POST /api/v1/esign/providers/esignbao/callback",
            "POST /api/v1/im/provider-callbacks/{channelKey}",
            "POST /api/v1/im/webhooks/{channelKey}",
            "POST /api/v1/payment/notifications/wechat",
            "POST /api/v1/public/share-links/{token}/bi-dashboard/query");

    private static final Set<String> ANONYMOUS_ONLY = Set.of(
            "GET /api/v1/credential-oauth/authorizations/{attemptId}/complete",
            "GET /api/v1/credential-oauth/callback/{registrationId}",
            "GET /api/v1/credential-oauth/result",
            "POST /api/v1/credential-oauth/callback/{registrationId}");

    private static final Set<String> KEY_ONLY = Set.of(
            "GET /api/v1/metadata-releases/receiver/identity",
            "GET /api/v1/metadata-releases/receiver/receipts/{idempotencyKey}",
            "GET /api/v1/metadata-releases/receiver/v2/receipts/{idempotencyKey}",
            "POST /api/v1/metadata-releases/receiver/v2/bundles",
            "POST /api/v1/metadata-releases/receiver/v2/installations/{installationId}/attachments/{artifactDigest}/{logicalKey}");

    private static final Set<String> KEY_OR_BEARER = Set.of(
            "DELETE /api/v1/mcp",
            "DELETE /api/v1/mcp/{code}",
            "GET /api/v1/async-jobs",
            "GET /api/v1/async-jobs/{jobId}",
            "GET /api/v1/auth/me",
            "GET /api/v1/data-exchange/jobs",
            "GET /api/v1/data-exchange/jobs/{jobId}",
            "GET /api/v1/mcp",
            "GET /api/v1/mcp/{code}",
            "PATCH /api/v1/async-jobs/{jobId}/progress",
            "POST /api/v1/async-jobs",
            "POST /api/v1/async-jobs/{jobId}/cancel",
            "POST /api/v1/async-jobs/{jobId}/retry",
            "POST /api/v1/data-exchange/export-jobs",
            "POST /api/v1/mcp",
            "POST /api/v1/mcp/{code}",
            "PUT /api/v1/async-jobs/{jobId}/result",
            "PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result");

    private static final Set<String> CUSTOMER = Set.of(
            "GET /api/v1/external-auth-challenges/{challengeId}",
            "GET /api/v1/files",
            "GET /api/v1/files/{fileCode}",
            "GET /api/v1/notifications/inbox",
            "GET /api/v1/notifications/inbox/unread-count",
            "POST /api/v1/external-auth-challenges/{challengeId}/response",
            "POST /api/v1/files/direct-upload",
            "POST /api/v1/files/presigned-uploads",
            "POST /api/v1/files/{fileCode}/access-urls",
            "POST /api/v1/files/{fileCode}/complete-upload",
            "POST /api/v1/notifications/inbox/read-all",
            "POST /api/v1/notifications/inbox/{inboxId}/read",
            "POST /api/v1/verifications/challenges/{challengeId}/verify",
            "POST /api/v1/verifications/email/challenges",
            "POST /api/v1/verifications/sms/challenges");

    private static final Set<String> GRANT = Set.of(
            "POST /api/v1/verification/grants/derive",
            "POST /api/v1/verifications/challenges/{challengeId}/verify",
            "POST /api/v1/verifications/email/challenges",
            "POST /api/v1/verifications/sms/challenges");

    private static final Map<String, AsyncJobWritebackOperation> WRITEBACK = Map.of(
            "PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result",
                    AsyncJobWritebackOperation.STEP_RESULT,
            "PATCH /api/v1/async-jobs/{jobId}/progress",
                    AsyncJobWritebackOperation.PROGRESS,
            "PUT /api/v1/async-jobs/{jobId}/result",
                    AsyncJobWritebackOperation.RESULT,
            "PUT /api/v1/file-parsing/tool-completions/managed-functions/{nativeId}",
                    AsyncJobWritebackOperation.NATIVE_RESULT);

    // Authentication self-service, protocol handlers and resource-specific authorization in application services.
    // A new SYS_USER handler without a static permission requires an explicit authorization review.
    private static final Map<String, Set<String>> DELEGATED = Map.ofEntries(
            Map.entry("AuthController", Set.of("changePassword", "me", "switchTenant", "tenants")),
            Map.entry("BiChartController", Set.of("createChart", "createChartDraft", "disableChart",
                    "discardChartDraft", "enableChart", "getChart", "getChartVersion", "listCharts",
                    "previewChart", "publishChart", "updateChartDraft", "updateChartMetadata", "validateChart")),
            Map.entry("BiDashboardManagementController", Set.of("createDashboard", "createDashboardDraft",
                    "disableDashboard", "discardDashboardDraft", "enableDashboard", "getDashboard",
                    "getDashboardVersion", "listDashboards", "previewDashboard", "publishDashboard",
                    "updateDashboardDraft", "updateDashboardMetadata", "updateNavigation", "validateDashboard")),
            Map.entry("BiDashboardShareController", Set.of("createDashboardShareLink")),
            Map.entry("BiDashboardViewerController", Set.of("authorizePng", "exportCsv", "getPublishedDashboard",
                    "listPublishedDashboards", "queryDashboard")),
            Map.entry("BiDatasetController", Set.of("createDataset", "createDatasetDraft", "disableDataset",
                    "discardDatasetDraft", "enableDataset", "getDataset", "getDatasetVersion", "listDatasets",
                    "previewDatasetDraft", "previewPublishedDataset", "publishDatasetDraft",
                    "publishedQueryCatalog", "updateDatasetDraft", "updateDatasetMetadata",
                    "validateDatasetDraft")),
            Map.entry("BiSemanticController", Set.of("createDimension", "createDimensionDraft", "createMetric",
                    "createMetricDraft", "disableDimension", "disableMetric", "discardDimensionDraft",
                    "discardMetricDraft", "enableDimension", "enableMetric", "getDimension",
                    "getDimensionVersion", "getMetric", "getMetricVersion", "listDimensions", "listMetrics",
                    "publishDimension", "publishMetric", "updateDimensionDraft", "updateDimensionMetadata",
                    "updateMetricDraft", "updateMetricMetadata", "validateDimension", "validateMetric")),
            Map.entry("IamInitializationHistoryController", Set.of("compare", "get", "list")),
            Map.entry("ImController", Set.of("availability")),
            Map.entry("InstalledResourceController", Set.of("find")),
            Map.entry("LedgerController", Set.of("catalog", "drill", "lineage", "query", "view")),
            Map.entry("McpServerController", Set.of("exchange", "stream")),
            Map.entry("MetadataPublicationController", Set.of("execute", "state")),
            Map.entry("MetadataRevisionController", Set.of("compare", "get", "list", "runtimeSupport")),
            Map.entry("ReportCatalogController", Set.of("boundDataset", "dataset", "datasets", "functions",
                    "limits", "metrics", "renderers")),
            Map.entry("ReportDefinitionController", Set.of("archive", "create", "createDraft", "draft", "enable",
                    "get", "page", "preview", "publish", "publishedByCode", "runtimeDefinition", "saveDraft",
                    "validate", "version", "versions")),
            Map.entry("ReportExecutionController", Set.of("cancel", "get", "listExecutionRequesters",
                    "listExecutions", "submit")),
            Map.entry("ReportOperationsController", Set.of("invalidateCache", "overview", "quotas", "trends")),
            Map.entry("ReportScheduleController", Set.of("create", "disable", "enable", "get", "list", "trigger",
                    "update")),
            Map.entry("ReportScheduleQueryController", Set.of("list")),
            Map.entry("ReportSnapshotController", Set.of("createExport", "get", "getExport",
                    "listSnapshotExports", "listSnapshots", "region", "slot", "viewer")),
            Map.entry("ReportSnapshotShareController", Set.of("create", "list", "revoke")));

    private static List<Endpoint> endpoints;

    @BeforeAll
    static void loadProductionRoutes() throws Exception {
        endpoints = ApiEndpointCatalog.discover();
        assertThat(endpoints).hasSizeGreaterThan(900);
        assertThat(endpoints).extracting(Endpoint::route).doesNotHaveDuplicates();
        System.out.printf("MVC_AUTH controllers=%d handlers=%d routes=%d public=%d sysUser=%d customer=%d grant=%d "
                        + "apiKey=%d writeback=%d permissions=%d actions=%d tenantRestricted=%d%n",
                endpoints.stream().map(endpoint -> endpoint.handler().getBeanType()).distinct().count(),
                endpoints.stream().map(Endpoint::handler).distinct().count(), endpoints.size(),
                routes(EndpointSecurityPolicy::publicApi).size(),
                routes(policy -> !policy.publicApi() && policy.principalTypes().contains(PrincipalType.SYS_USER)).size(),
                routes(policy -> policy.principalTypes().contains(PrincipalType.CUSTOMER)).size(),
                routes(policy -> policy.principalTypes().contains(PrincipalType.GRANT)).size(),
                routes(policy -> policy.authenticationMethods().contains(AuthenticationMethod.API_KEY)).size(),
                routes(policy -> policy.asyncJobWritebackOperation() != null).size(),
                routes(policy -> policy.permission() != null).size(),
                endpoints.stream().filter(endpoint -> endpoint.policy().permission() != null)
                        .map(endpoint -> endpoint.policy().permission().permissionCode()).distinct().count(),
                routes(policy -> policy.tenantType() != null).size());
    }

    @Test
    void publicAndNonDefaultIdentitiesAreLimitedToReviewedRoutes() {
        assertThat(routes(EndpointSecurityPolicy::publicApi)).isEqualTo(PUBLIC);
        assertThat(routes(policy -> policy.principalTypes().contains(PrincipalType.CUSTOMER))).isEqualTo(CUSTOMER);
        assertThat(routes(policy -> policy.principalTypes().contains(PrincipalType.GRANT))).isEqualTo(GRANT);
        assertThat(routes(policy -> policy.asyncJobWritebackOperation() != null)).isEqualTo(WRITEBACK.keySet());
        for (var endpoint : endpoints) {
            var route = endpoint.route();
            var policy = endpoint.policy();
            assertThat(policy.asyncJobWritebackOperation()).as(route).isEqualTo(WRITEBACK.get(route));
            var expected = EnumSet.noneOf(PrincipalType.class);
            if (policy.publicApi()) {
                assertThat(policy.permission()).as(route).isNull();
                assertThat(policy.tenantType()).as(route).isNull();
                if (route.contains(" /api/v1/auth/") && !route.contains("/dingtalk/")) {
                    expected.add(PrincipalType.SYS_USER);
                }
            } else {
                if (CUSTOMER.contains(route)) expected.add(PrincipalType.CUSTOMER);
                if (GRANT.contains(route)) expected.add(PrincipalType.GRANT);
                if (!route.contains(" /api/v1/notifications/inbox")
                        && !route.equals("POST /api/v1/verification/grants/derive")
                        && policy.asyncJobWritebackOperation() != AsyncJobWritebackOperation.NATIVE_RESULT) {
                    expected.add(PrincipalType.SYS_USER);
                }
            }
            assertThat(policy.principalTypes()).as(route).isEqualTo(expected);
        }
    }

    @Test
    void permittedAuthenticationMethodsAndPublishedAlternativesAgree() {
        var api = new OpenApiConfiguration();
        var customizer = api.endpointSecurityOperationCustomizer();
        assertThat(routes(policy -> policy.authenticationMethods().equals(Set.of(AuthenticationMethod.API_KEY))))
                .isEqualTo(KEY_ONLY);
        assertThat(routes(policy -> policy.authenticationMethods().contains(AuthenticationMethod.ANONYMOUS)))
                .isEqualTo(ANONYMOUS_ONLY);
        assertThat(routes(policy -> policy.authenticationMethods().containsAll(
                Set.of(AuthenticationMethod.API_KEY, AuthenticationMethod.BEARER)))).isEqualTo(KEY_OR_BEARER);
        for (var endpoint : endpoints) {
            var route = endpoint.route();
            var policy = endpoint.policy();
            var expected = KEY_ONLY.contains(route) ? Set.of(AuthenticationMethod.API_KEY)
                    : KEY_OR_BEARER.contains(route) ? Set.of(AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY)
                    : ANONYMOUS_ONLY.contains(route) ? Set.of(AuthenticationMethod.ANONYMOUS)
                    : Set.of(AuthenticationMethod.BEARER);
            assertThat(policy.authenticationMethods()).as(route).isEqualTo(expected);
            var operation = customizer.customize(new Operation(), endpoint.handler());
            // Both grouped and global customizers can run on the same OpenAPI operation.
            customizer.customize(operation, endpoint.handler());
            if (policy.publicApi()) {
                assertThat(operation.getSecurity()).as(route).isNullOrEmpty();
                continue;
            }
            Set<String> alternatives = new HashSet<>();
            if (expected.contains(AuthenticationMethod.BEARER) && !policy.principalTypes().isEmpty()) {
                alternatives.add("bearerAuth");
            }
            if (expected.contains(AuthenticationMethod.API_KEY)) alternatives.add("apiKeyAuth");
            if (WRITEBACK.containsKey(route)) alternatives.add("asyncJobWritebackAuth");
            assertThat(operation.getSecurity()).as(route).isNotEmpty()
                    .allSatisfy(requirement -> assertThat(requirement).hasSize(1))
                    .extracting(requirement -> requirement.keySet().iterator().next())
                    .containsExactlyInAnyOrderElementsOf(alternatives);
        }
    }

    @Test
    void sysUserRoutesUseConcretePermissionsAndTheReviewedDataScopeOrDelegateExplicitly() {
        var delegated = endpoints.stream().filter(endpoint -> !endpoint.policy().publicApi()
                        && endpoint.policy().principalTypes().equals(Set.of(PrincipalType.SYS_USER))
                        && endpoint.policy().permission() == null)
                .collect(Collectors.groupingBy(endpoint -> endpoint.handler().getBeanType().getSimpleName(),
                        Collectors.mapping(endpoint -> endpoint.handler().getMethod().getName(), Collectors.toSet())));
        assertThat(delegated).isEqualTo(DELEGATED);
        for (var endpoint : endpoints) {
            var policy = endpoint.policy();
            if (policy.tenantType() != null) {
                assertThat(policy.tenantType().value()).as(endpoint.route()).containsExactly("ADMIN");
            }
            var permission = policy.permission();
            if (permission == null) continue;
            assertThat(policy.principalTypes()).as(endpoint.route()).containsExactly(PrincipalType.SYS_USER);
            var code = PermissionCode.parse(permission.permissionCode());
            assertThat(code.wildcard()).as(endpoint.route()).isFalse();
            String scopeResource = switch (code.resourceCode()) {
                case "iam:api-key" -> "iam";
                case "iam:user" -> endpoint.route().equals("POST /api/v1/iam/employees") ? "iam:user" : "iam";
                case "cache:runtime" -> "cache:policy";
                case "credential:oauth" -> "credential:record";
                default -> code.module().equals("im") ? "im" : code.resourceCode();
            };
            assertThat(permission.resourceCode()).as(endpoint.route()).isEqualTo(scopeResource);
            assertThat(permission.scope()).as(endpoint.route()).isEqualTo(DataScopeType.ALL);
        }
    }

    private static Set<String> routes(Predicate<EndpointSecurityPolicy> filter) {
        return endpoints.stream().filter(endpoint -> filter.test(endpoint.policy()))
                .map(Endpoint::route).collect(Collectors.toSet());
    }
}
