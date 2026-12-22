package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReleaseResourceCatalogPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired ReleaseResourceCatalogService catalog;

    @Test
    void resourceDirectoryKeepsSameCodesInTwoAppsSeparateAndKeepsLongIdsExact() {
        long first = 910000000000000001L;
        long second = 910000000000000002L;
        for (long app : new long[] {1, 2}) {
            jdbc.update("insert into report_definition(id,app_id,code,name,enabled,created_by,updated_by,created_at,updated_at,version_no) "
                    + "values(?,?,'catalog-same-code',?,true,1,1,now(),now(),0)",
                    app == 1 ? first : second, app, "Catalog App " + app);
        }
        var page = catalog.resources(access(1), "REPORT_VERSION", MetadataScope.APP, "catalog-same-code", PageRequest.of(1, 20));
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(Long.toString(first));
            assertThat(item.code()).isEqualTo("catalog-same-code");
            assertThat(item.label()).isEqualTo("Catalog App 1");
            assertThat(item.metadataScope()).isEqualTo(MetadataScope.APP);
            assertThat(item.tenantCode()).isNull();
        });
        assertThat(catalog.resources(access(2), "REPORT_VERSION", MetadataScope.APP, "catalog-same-code", PageRequest.of(1, 20))
                .items()).extracting(ReleaseResourceCatalogService.Resource::id).containsExactly(Long.toString(second));
    }

    @Test
    void refusesUnsupportedScopesAndNeverTreatsClientScopeAsAnAppOverride() {
        assertThatThrownBy(() -> catalog.resources(access(1), "REPORT_VERSION", MetadataScope.GLOBAL, null, PageRequest.of(1, 20)))
                .hasMessageContaining("RELEASE_TYPE_SCOPE_UNSUPPORTED");
        assertThatThrownBy(() -> catalog.resources(access(1), "UNKNOWN_TYPE", MetadataScope.APP, null, PageRequest.of(1, 20)))
                .hasMessageContaining("UNSUPPORTED_DEPENDENCY_TYPE");
        assertThat(catalog.resources(access(1), "REPORT_VERSION", MetadataScope.APP, "%' OR true --", PageRequest.of(1, 20)).items()).isEmpty();
    }

    @Test
    void allTwentyFiveNativeDirectoriesExecuteRealScopedPostgresQueries() {
        var directory = new io.saasforge.app.metadatarelease.adapter.JdbcReleaseResourceDirectory(jdbc);
        var types = java.util.List.of("REPORT_VERSION", "BI_DATASET_VERSION", "BI_DIMENSION", "BI_METRIC_VERSION", "BI_CHART", "BI_DASHBOARD",
                "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE", "CACHE_POLICY", "MESSAGE_EVENT_RULE", "MESSAGE_TEMPLATE",
                "WORKFLOW_TEMPLATE", "FILE_PARSE_PROFILE", "DOCUMENT_TEMPLATE", "CONTRACT_TEMPLATE", "IAM_INITIALIZATION_TEMPLATE", "AI_PROMPT",
                "AGENT_RELEASE", "AGENT_SKILL_RELEASE", "AGENT_CAPABILITY", "AGENT_POLICY", "SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE");
        for (long app : new long[] {1, 2}) for (String type : types) {
            assertThat(directory.list(access(app), type, MetadataScope.APP, "no-fixture-with-this-code", PageRequest.of(1, 20)).items()).isEmpty();
        }
    }

    @Test
    void releaseReadAloneDoesNotExposeNativeTypesOrResourceNames() {
        var trusted = context(1);
        var restricted = new io.saasforge.security.SecurityContext(trusted.tenantContext(), trusted.appContext(), trusted.actor(),
                java.util.Set.of(), java.util.Set.of("metadata-release:bundle:read"), java.util.List.of(), "catalog-permission-test").withSessionId(77L);
        var readOnly = new io.saasforge.metadatarelease.core.model.ReleaseAccess(1L, trusted.appCode(), 1L,
                new io.saasforge.metadatarelease.core.model.ReleaseActor(io.saasforge.security.PrincipalType.SYS_USER, 1L, null), restricted);
        assertThat(catalog.types(readOnly)).isEmpty();
        assertThatThrownBy(() -> catalog.resources(readOnly, "REPORT_VERSION", MetadataScope.APP, null, PageRequest.of(1, 20)))
                .isInstanceOf(io.saasforge.reporting.application.common.ReportingRuntimeException.class);
    }
}
