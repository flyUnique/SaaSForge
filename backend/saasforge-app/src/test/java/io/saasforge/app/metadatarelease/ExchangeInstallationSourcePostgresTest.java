package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real owner queries and fresh IAM authorization; contributor admission and finalizers are separate gates. */
class ExchangeInstallationSourcePostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired io.saasforge.iam.application.IamAuthenticationService sourceAuthentication;
    @Autowired ExchangeInstallationService installations;
    @Autowired ExchangeTemplateRepository templates;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void sameCodesInTwoAppsAndTwoTenantsUseExactSourceFactsAndFreshOwnerAuthority(long appId) {
        registerTenant(appId, 970601L);
        registerTenant(appId, 970602L);
        var caller = context(appId);
        var owners = List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 970601L),
                new NativeMetadataOwner(MetadataScope.TENANT, appId, 970602L));
        var resources = new java.util.ArrayList<Source>();
        for (int i = 0; i < owners.size(); i++) {
            var owner = owners.get(i);
            var actual = create(owner, i + 1);
            resources.add(actual);
            assertThat(installations.resolveExactRevision(caller, owner, io.saasforge.dataexchange.application.common.ExchangeResourceType.DATA_SOURCE,
                    "EXACT_SOURCE", i + 1).versionId()).isEqualTo(actual.sourceVersionId());
            assertThat(installations.resolveExactRevision(caller, owner, io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY,
                    "EXACT_QUERY", i + 1).versionId()).isEqualTo(actual.queryVersionId());
            assertThat(installations.resolveExactRevision(caller, owner, io.saasforge.dataexchange.application.common.ExchangeResourceType.TEMPLATE,
                    "EXACT_TEMPLATE", i + 1).versionId()).isEqualTo(actual.templateVersionId());
            assertThatThrownBy(() -> installations.resolveExactRevision(caller, owner,
                    io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY, "EXACT_QUERY", 99))
                    .hasMessage("EXCHANGE_INSTALLATION_SOURCE_VERSION_UNAVAILABLE");
            var source = installations.exportDataSourceExact(caller, new NativeMetadataSelection(owner, "EXACT_SOURCE", actual.sourceVersionId()));
            var query = installations.exportQueryExact(caller, new NativeMetadataSelection(owner, "EXACT_QUERY", actual.queryVersionId()));
            var template = installations.exportTemplateExact(caller, new NativeMetadataSelection(owner, "EXACT_TEMPLATE", actual.templateVersionId()));
            assertThat(source.sourceRevision()).isEqualTo(i + 1);
            assertThat(source.resourcePolicyJson()).contains("\"maxPoolSize\":" + (11 + i));
            assertThat(source.parent().enabled()).isFalse();
            assertThat(query.dataSource().scope()).isEqualTo(owner.scope().name());
            assertThat(query.dataSource().tenantCode()).isEqualTo(owner.tenantId() == null ? null : "exact-tenant-" + owner.tenantId());
            assertThat(query.maxRows()).isEqualTo(110 + i);
            assertThat(query.timeoutSeconds()).isEqualTo(20 + i);
            assertThat(template.maxRows()).isEqualTo(210 + i);
            assertThat(template.timeoutSeconds()).isEqualTo(30 + i);
            assertThat(template.parent().enabled()).isFalse();
            assertThat(template.direction()).isEqualTo(i == 0 ? ExchangeDirection.EXPORT : ExchangeDirection.IMPORT);
            assertThat(template.attachmentLogicalKey()).isEqualTo(i == 0 ? null : "workbook");
            if (i == 0) {
                assertThat(template.query().scope()).isEqualTo("APP");
                assertThat(template.query().revisionNo()).isEqualTo(1);
            }
            assertThat(caller.tenantId()).isEqualTo(1L);
            assertThat(caller.actor().actorId()).isEqualTo(1L);
            var otherApp = new NativeMetadataOwner(owner.scope(), appId == 1 ? 2L : 1L, owner.tenantId());
            assertThatThrownBy(() -> installations.exportQueryExact(caller, new NativeMetadataSelection(otherApp, "EXACT_QUERY", actual.queryVersionId())))
                    .hasMessage("EXCHANGE_INSTALLATION_OWNER_DENIED");
            var wrongOwner = owners.get((i + 1) % owners.size());
            assertThatThrownBy(() -> installations.exportQueryExact(caller, new NativeMetadataSelection(wrongOwner, "EXACT_QUERY", actual.queryVersionId())))
                    .hasMessage("EXCHANGE_INSTALLATION_SOURCE_VERSION_UNAVAILABLE");
        }
        var firstTenant = resources.get(1);
        jdbc.update("delete from sys_role_permission where role_id=? and permission_id in"
                + " (select id from sys_permission where permission_code='data-exchange:query:read')", 970601L + 10_000_000L);
        assertThatThrownBy(() -> installations.exportQueryExact(caller,
                new NativeMetadataSelection(owners.get(1), "EXACT_QUERY", firstTenant.queryVersionId())))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        var appResource = resources.getFirst();
        var published = sources.findExactVersion(appId, null, appResource.sourceId(), appResource.sourceVersionId()).orElseThrow();
        assertThat(sources.transitionVersion(appId, published.securityRevoke(1L, Instant.now()),
                ExchangeVersionStatus.PUBLISHED, published.contentDigest())).isTrue();
        assertThatThrownBy(() -> installations.exportQueryExact(caller,
                new NativeMetadataSelection(owners.getFirst(), "EXACT_QUERY", appResource.queryVersionId())))
                .hasMessage("EXCHANGE_INSTALLATION_DEPENDENCY_UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void exportsCompleteNativeQueryAndSourceClosureWithExactTenantProvenanceAndNoSourceConnectionData(long appId) {
        registerTenant(appId, 970603L);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 970603L);
        var nativeSource = create(owner, 3);
        var caller = access(appId);
        var exporter = new io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter(installations,
                new io.saasforge.metadatarelease.core.json.PortableArtifactJson(),
                sourceAuthentication);
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("EXCHANGE_QUERY_VERSION", "TENANT", caller.appCode(),
                "exact-tenant-970603", "EXACT_QUERY");
        var artifact = exporter.export(caller, new io.saasforge.metadatarelease.core.model.ExportRequest(key, nativeSource.queryVersionId(), "source-env"));
        assertThat(artifact.dependencies()).hasSize(1);
        var dependency = exporter.exportDependency(caller, artifact.dependencies().getFirst());
        assertThat(dependency.ref().key().resourceType()).isEqualTo("EXCHANGE_DATA_SOURCE");
        assertThat(dependency.ref().key().tenantCode()).isEqualTo(key.tenantCode());
        assertThat(dependency.environmentRequirements()).hasSize(2);
        assertThat(dependency.payloadJson()).contains("maxPoolSize", "TENANT_DEDICATED");
        assertThat(dependency.payloadJson()).doesNotContain("source-only", "configRef", "connectionConfig", "credential", "password");
        assertThat(artifact.payloadJson()).contains("maxRows", "timeoutSeconds", "enabled", "dataSource");
        assertThat(exporter.exportDependency(caller, artifact.ref())).isEqualTo(artifact);
        var stale = new io.saasforge.metadatarelease.core.model.ArtifactRef(artifact.ref().key(), "source-env", "3", "f".repeat(64));
        assertThatThrownBy(() -> exporter.exportDependency(caller, stale)).hasMessage("EXCHANGE_RELEASE_SOURCE_CHANGED");
        assertThat(caller.securityContext().tenantId()).isEqualTo(1L);
    }

    private Source create(NativeMetadataOwner owner, int ordinal) {
        var now = Instant.now();
        var scope = owner.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT;
        long sourceId = IdWorker.getId(), sourceVersionId = IdWorker.getId(), queryId = IdWorker.getId(), queryVersionId = IdWorker.getId();
        long templateId = IdWorker.getId(), templateVersionId = IdWorker.getId();
        var source = ExchangeDataSource.create(sourceId, owner.appId(), "EXACT_SOURCE", scope, owner.tenantId(), now).disable(now);
        var sourceDraft = ExchangeDataSourceVersion.draft(sourceVersionId, sourceId, ordinal, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.source-only", "{}", "{\"maxPoolSize\":" + (10 + ordinal) + "}",
                TenantIsolationMode.TENANT_DEDICATED, 1L, now);
        var sourceSubmitted = sourceDraft.submit(1L, now);
        var sourcePublished = sourceSubmitted.approve(90002L, now);
        var query = ExchangeQuery.create(queryId, owner.appId(), "EXACT_QUERY", scope, owner.tenantId(), now).disable(now);
        var queryDraft = ExchangeQueryVersion.draft(queryVersionId, queryId, ordinal, ExchangeConfigSource.ONLINE,
                "select amount from public.entries", QueryDataScope.PLATFORM, sourceId, sourceVersionId, sourcePublished.contentDigest(),
                null, "{}", "[]", 109 + ordinal, 19 + ordinal, 1L, now);
        var querySubmitted = queryDraft.submit(1L, now);
        var queryPublished = querySubmitted.approve(90002L, now);
        boolean platform = owner.tenantId() == null;
        var template = ExchangeTemplate.create(templateId, owner.appId(), "EXACT_TEMPLATE", platform ? ExchangeDirection.EXPORT : ExchangeDirection.IMPORT, scope, owner.tenantId(), now).disable(now);
        var templateDraft = ExchangeTemplateVersion.draft(templateVersionId, templateId, ordinal, ExchangeConfigSource.ONLINE,
                platform ? ExchangeProcessingMode.DIRECT_WRITE : ExchangeProcessingMode.STRICT_TEMPLATE,
                platform ? null : "source-environment-file-" + ordinal, platform ? queryVersionId : null,
                platform ? null : "REGISTERED_IMPORT_HANDLER", platform ? null : ImportCommitMode.PARTIAL,
                platform ? null : ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheetName\":\"Rows\",\"headers\":[\"amount\"]}", 209 + ordinal, 29 + ordinal, 1L, now);
        var templateSubmitted = templateDraft.submit(1L, now);
        var templatePublished = templateSubmitted.approve(90002L, now);
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(owner.appId(), source);
            sources.createVersion(owner.appId(), sourceDraft);
            assertThat(sources.transitionVersion(owner.appId(), sourceSubmitted, ExchangeVersionStatus.DRAFT, sourceDraft.contentDigest())).isTrue();
            assertThat(sources.transitionVersion(owner.appId(), sourcePublished, ExchangeVersionStatus.PENDING_REVIEW, sourceSubmitted.contentDigest())).isTrue();
            queries.saveQuery(owner.appId(), query);
            queries.createVersion(owner.appId(), queryDraft);
            assertThat(queries.transitionVersion(owner.appId(), querySubmitted, ExchangeVersionStatus.DRAFT, queryDraft.contentDigest())).isTrue();
            assertThat(queries.transitionVersion(owner.appId(), queryPublished, ExchangeVersionStatus.PENDING_REVIEW, querySubmitted.contentDigest())).isTrue();
            templates.saveTemplate(owner.appId(), template);
            templates.createVersion(owner.appId(), templateDraft);
            assertThat(templates.transitionVersion(owner.appId(), templateSubmitted, ExchangeVersionStatus.DRAFT, templateDraft.contentDigest())).isTrue();
            assertThat(templates.transitionVersion(owner.appId(), templatePublished, ExchangeVersionStatus.PENDING_REVIEW, templateSubmitted.contentDigest())).isTrue();
        });
        return new Source(sourceId, sourceVersionId, queryVersionId, templateVersionId);
    }

    private void registerTenant(long appId, long tenantId) {
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(?,?,'Exact Tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing", tenantId, "exact-tenant-" + tenantId);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,?,'ACTIVE',now(),now()) on conflict do nothing",
                tenantId + 1_000_000L, tenantId);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)"
                + " values(?,?,?,'ACTIVE',now(),now(),now()) on conflict do nothing", tenantId + appId * 2_000_000L, tenantId, appId);
        long roleId = tenantId + 10_000_000L;
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                + " values(?,?,'EXACT_SOURCE_READER','Exact Reader','INTERNAL','ACTIVE',now(),now()) on conflict do nothing", roleId, tenantId);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,1,?,now()) on conflict do nothing",
                tenantId + 11_000_000L, tenantId, roleId);
        for (String code : List.of("data-exchange:data-source:read", "data-exchange:query:read", "data-exchange:template:read")) {
            var permissionId = jdbc.queryForObject("select id from sys_permission where permission_code=?", Long.class, code);
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,?,?,?,now()) on conflict do nothing",
                    IdWorker.getId(), tenantId, roleId, permissionId);
        }
    }

    private record Source(Long sourceId, Long sourceVersionId, Long queryVersionId, Long templateVersionId) { }
}
