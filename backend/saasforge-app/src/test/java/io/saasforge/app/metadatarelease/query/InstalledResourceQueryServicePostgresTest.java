package io.saasforge.app.metadatarelease.query;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Testcontainers(disabledWithoutDocker = true)
class InstalledResourceQueryServicePostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private PGSimpleDataSource source;
    private JdbcTemplate jdbc;
    private InstalledResourceQueryService service;

    @BeforeEach
    void prepareProjectionFixtures() {
        source = spy(new PGSimpleDataSource());
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        jdbc.execute("create table report_definition(id bigint, app_id bigint, code text)");
        jdbc.execute("create table bi_dataset(id bigint, app_id bigint)");
        jdbc.execute("create table exchange_query(id bigint, app_id bigint, metadata_scope text, tenant_id bigint, query_code text, current_published_version_id bigint)");
        jdbc.execute("create table exchange_query_version(id bigint, query_id bigint, data_source_version_id bigint)");
        jdbc.execute("create table exchange_data_source_version(id bigint, data_source_id bigint)");
        jdbc.execute("create table exchange_data_source(id bigint, app_id bigint, metadata_scope text)");
        jdbc.execute("create table exchange_data_source_tenant_grant(data_source_id bigint, tenant_id bigint)");
        jdbc.execute("create table metadata_release_resource_mapping(id bigint, app_id bigint, resource_type text, local_resource_id bigint, installed_at timestamptz)");
        jdbc.execute("create table metadata_release_step(id bigint, app_id bigint, installation_id bigint, mapping_id bigint, resource_type text, state text, finished_at timestamptz)");
        jdbc.execute("create table metadata_release_installation(id bigint, app_id bigint, state text, created_at timestamptz)");
        jdbc.execute("create table metadata_version_route_revision(policy_id bigint, revision bigint, policy_json jsonb)");
        jdbc.execute("create table metadata_version_route_policy(id bigint, metadata_scope text, app_id bigint, resource_type text, resource_key text, environment_code text, active_revision bigint, paused boolean)");
        jdbc.execute("alter table report_definition add column current_published_version_id bigint, add column enabled boolean default false");
        jdbc.execute("alter table bi_dataset add column current_published_version_id bigint, add column enabled boolean default false");
        jdbc.execute("alter table exchange_query add column enabled boolean default false");
        jdbc.execute("create table metadata_release_application(id bigint,app_id bigint,operation text,applied_at timestamptz)");
        jdbc.execute("create table metadata_release_application_item(app_id bigint,application_id bigint,resource_type text,resource_id bigint,after_head_json jsonb)");
        service = new InstalledResourceQueryService(source, "test", (context, request) -> PermissionDecision.allowed());
    }

    @Test
    void projectionUsesTheCompleteCurrentMigrationSchema() {
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();

        assertThat(service.find(context(1, "report:definition:read"), "REPORT_VERSION", List.of(101L))).isEmpty();
        assertThat(service.find(context(1, "bi:dataset:read"), "BI_DATASET_VERSION", List.of(101L))).isEmpty();
        assertThat(service.find(context(1, "data-exchange:query:read"), "EXCHANGE_QUERY_VERSION", List.of(101L))).isEmpty();
    }

    @Test
    void formalApplicationProjectionTracksCurrentHeadIndependentlyFromNativeCurrentRoute() {
        jdbc.update("insert into report_definition values(101,1,'formal',111,true)");
        installed(1,101,"REPORT_VERSION",901,"READY");
        routePolicy(301, 1, "REPORT_VERSION", "formal", "test", 1L, false);
        jdbc.update("update metadata_version_route_revision set policy_json=null where policy_id=301");
        jdbc.update("insert into metadata_release_application values(801,1,'APPLY',now())");
        jdbc.update("insert into metadata_release_application_item values(1,801,'REPORT_VERSION',101,?::jsonb)", afterHead(111L, true));
        var status=service.find(context(1,"report:definition:read"),"REPORT_VERSION",List.of(101L)).getFirst();
        assertThat(status.managed()).isFalse();
        assertThat(status.toString()).contains("applicationStatus=APPLIED", "applicationId=801");
        jdbc.update("update report_definition set current_published_version_id=112 where id=101");
        assertThat(service.find(context(1,"report:definition:read"),"REPORT_VERSION",List.of(101L)).getFirst().toString())
                .contains("applicationStatus=LOCAL_CHANGED");
        jdbc.update("insert into metadata_release_application values(802,1,'REVERT',now()+interval '1 second')");
        jdbc.update("insert into metadata_release_application_item values(1,802,'REPORT_VERSION',101,?::jsonb)", afterHead(null, false));
        jdbc.update("update report_definition set current_published_version_id=null,enabled=false where id=101");
        assertThat(service.find(context(1,"report:definition:read"),"REPORT_VERSION",List.of(101L)).getFirst().toString())
                .contains("applicationStatus=REVERTED", "applicationId=802");
    }

    @Test
    void batchesTwoAppsAndKeepsLatestInstallationIndependentFromActiveRevision() throws Exception {
        jdbc.update("insert into report_definition values (101, 1, 'sales'), (102, 1, 'orders'), (201, 2, 'sales')");
        installed(1, 101, "REPORT_VERSION", 901, "READY");
        installed(1, 102, "REPORT_VERSION", 902, "READY");
        installed(2, 201, "REPORT_VERSION", 903, "READY");
        routePolicy(301, 1, "REPORT_VERSION", "sales", "test", 1L, false);
        routePolicy(302, 2, "REPORT_VERSION", "sales", "test", 1L, true);
        jdbc.update("insert into metadata_release_installation values (999, 1, 'FAILED', '2026-09-29T00:00:00Z')");
        jdbc.update("insert into metadata_release_step values (999, 1, 999, 901, 'REPORT_VERSION', 'SUCCEEDED', now())");
        clearInvocations(source);

        var rows = service.find(context(1, "report:definition:read"), "REPORT_VERSION", List.of(101L, 102L, 201L));
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst()).isEqualTo(new InstalledResourceQueryService.Status(
                "101", "999", "FAILED", true, "ACTIVE", null, null));
        assertThat(rows.get(1).managed()).isFalse();
        verify(source, times(1)).getConnection();
        assertThat(service.find(context(2, "report:definition:read"), "REPORT_VERSION", List.of(101L, 201L)))
                .containsExactly(new InstalledResourceQueryService.Status("201", "903", "READY", true, "PAUSED", null, null));
    }

    @Test
    void reportsDraftPoliciesAsUnmanagedAndIgnoresOtherEnvironments() {
        jdbc.update("insert into report_definition values (101, 1, 'sales'), (102, 1, 'orders')");
        installed(1, 101, "REPORT_VERSION", 901, "READY");
        installed(1, 102, "REPORT_VERSION", 902, "READY");
        routePolicy(301, 1, "REPORT_VERSION", "sales", "test", null, false);
        routePolicy(302, 1, "REPORT_VERSION", "orders", "other", 1L, false);
        assertThat(service.find(context(1, "report:definition:read"), "REPORT_VERSION", List.of(101L, 102L)))
                .containsExactly(new InstalledResourceQueryService.Status("101", "901", "READY", false, null, null, null),
                        new InstalledResourceQueryService.Status("102", "902", "READY", false, null, null, null));
    }

    @Test
    void dependenciesRemainScopedAndDoNotClaimUnsupportedRouteAuthority() {
        jdbc.update("insert into bi_dataset values (101, 1), (201, 2)");
        installed(1, 101, "BI_DATASET_VERSION", 901, "READY");
        installed(2, 201, "BI_DATASET_VERSION", 902, "READY");
        routePolicy(301, 1, "BI_DATASET_VERSION", "dataset", "test", 1L, false);
        assertThat(service.find(context(1, "bi:dataset:read"), "BI_DATASET_VERSION", List.of(101L, 201L)))
                .containsExactly(new InstalledResourceQueryService.Status("101", "901", "READY", false, null, null, null));
        assertThat(service.find(context(2, "bi:dataset:read"), "BI_DATASET_VERSION", List.of(101L, 201L)))
                .extracting(InstalledResourceQueryService.Status::resourceId).containsExactly("201");
    }

    @Test
    void queryVisibilityRequiresCurrentTenantOrManagementOrPublishedGrant() {
        jdbc.update("insert into exchange_query values (101, 1, 'APP', null, 'shared', null), (102, 1, 'TENANT', 2, 'private', null), (103, 1, 'TENANT', 1, 'own', null), (201, 2, 'APP', null, 'shared', null)");
        for (long id : List.of(101L, 102L, 103L)) installed(1, id, "EXCHANGE_QUERY_VERSION", id + 800, "READY");
        installed(2, 201, "EXCHANGE_QUERY_VERSION", 1001, "READY");
        assertThat(service.find(context(1, "data-exchange:query:read"), "EXCHANGE_QUERY_VERSION", List.of(101L, 102L, 103L, 201L)))
                .extracting(InstalledResourceQueryService.Status::resourceId).containsExactly("103");
        assertThat(service.find(context(1, "data-exchange:query:read", "data-exchange:query:approve"), "EXCHANGE_QUERY_VERSION", List.of(101L, 102L, 103L, 201L)))
                .extracting(InstalledResourceQueryService.Status::resourceId).containsExactly("101", "103");
        assertThat(service.find(context(2, "data-exchange:query:read", "data-exchange:query:approve"), "EXCHANGE_QUERY_VERSION", List.of(101L, 201L)))
                .extracting(InstalledResourceQueryService.Status::resourceId).containsExactly("201");
    }

    @Test
    void readPermissionsDoNotRequireMetadataReleasePermissionsAndRejectMissingRights() {
        for (String type : List.of("REPORT_VERSION", "BI_DATASET_VERSION", "EXCHANGE_QUERY_VERSION")) {
            assertThatThrownBy(() -> service.find(context(1), type, List.of(101L))).isInstanceOf(RuntimeException.class);
        }
        AuthorizationPort denied = (context, request) -> PermissionDecision.denied("AUTH_FORBIDDEN", "denied");
        var deniedService = new InstalledResourceQueryService(source, "test", denied);
        assertThatThrownBy(() -> deniedService.find(context(1, "data-exchange:query:read"), "EXCHANGE_QUERY_VERSION", List.of(101L)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void boundsResourceIdsAndRejectsUnsupportedResourceTypesBeforeQuerying() {
        var context = context(1, "report:definition:read");
        assertThat(service.find(context, "REPORT_VERSION", List.of())).isEmpty();
        assertThatThrownBy(() -> service.find(context, "REPORT_VERSION", LongStream.rangeClosed(1, 101).boxed().toList()))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.find(context, "REPORT_VERSION", List.of(0L))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.find(context, "DATA_SOURCE", List.of(1L))).isInstanceOf(RuntimeException.class);
    }

    private void routePolicy(long id, long appId, String type, String key, String environment, Long revision, boolean paused) {
        jdbc.update("insert into metadata_version_route_policy values (?, 'APP', ?, ?, ?, ?, ?, ?)",
                id, appId, type, key, environment, revision, paused);
        if (revision != null) {
            jdbc.update("insert into metadata_version_route_revision values (?, ?, '{}'::jsonb)", id, revision);
        }
    }

    private String afterHead(Long publishedVersionId, boolean enabled) {
        var json = new PortableArtifactJson();
        String state = "{\"currentPublishedVersionId\":"
                + (publishedVersionId == null ? "null" : "\"" + publishedVersionId + "\"")
                + ",\"enabled\":" + enabled + "}";
        return json.canonicalJson(new ExistingHead(
                new ResourceKey("REPORT_VERSION", new NativeMetadataOwner(MetadataScope.APP, 1L, null), "formal"),
                101L, new NativeMetadataRevision.Counter(1L), state, json.digest(state)));
    }

    private void installed(long appId, long resourceId, String type, long installationId, String state) {
        jdbc.update("insert into metadata_release_resource_mapping values (?, ?, ?, ?, '2026-09-28T00:00:00Z')", installationId, appId, type, resourceId);
        jdbc.update("insert into metadata_release_installation values (?, ?, ?, '2026-09-28T00:00:00Z')", installationId, appId, state);
        jdbc.update("insert into metadata_release_step values (?, ?, ?, ?, ?, 'SUCCEEDED', now())", installationId, appId, installationId, installationId, type);
    }

    private SecurityContext context(long appId, String... permissions) {
        return new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "app" + appId, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 11L, "reader", "INTERNAL"), Set.of(), Set.of(permissions),
                List.of(), "test").withSessionId(77L);
    }
}
