package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeCodeReusePostgresTest extends MetadataApplicationPostgresFixture {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Autowired ExchangeInstallationReuseService reuse;
    @Autowired ExchangeInstallationService exports;
    @Autowired ExchangeInstallationValidationService validation;
    @Autowired ExchangeTemplateRepository templates;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService runtimeBindings;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void onlineQueryWithoutFixedConfigurationContinuesThroughCandidatePreparation(long appId) {
        var fixture = install(appId, 104_000_000L + appId * 10_000, "online_reuse_" + appId);
        var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
        var caller = context(appId);
        var original = queries.findAppSharedVersion(appId, fixture.versionIds()[0]).orElseThrow();
        var source = exchangeCandidates.findByVersion(owner, ExchangeResourceType.QUERY, original.versionId())
                .orElseThrow().bindings().dataSource();
        long queryId = IdWorker.getId();
        long versionId = IdWorker.getId();
        var now = Instant.now();
        String code = "online_unbound_" + appId;
        var draft = ExchangeQueryVersion.draft(versionId, queryId, 1, ExchangeConfigSource.ONLINE, original.sql(),
                original.dataScope(), original.dataSourceId(), original.dataSourceVersionId(), original.dataSourceVersionDigest(),
                original.securityScopeContract(), original.parameterSchemaJson(), original.outputSchemaJson(),
                original.maxRows(), original.queryTimeoutSeconds(), 1L, now);
        var submitted = draft.submit(1L, now);
        var published = submitted.approveByPrivilegedReviewer(1L, now);
        transactions.executeWithoutResult(status -> {
            queries.saveQuery(appId, new ExchangeQuery(queryId, appId, code, MetadataScope.APP, null, null, true, now, now));
            queries.createVersion(appId, draft);
            assertThat(queries.transitionVersion(appId, submitted, draft.status(), draft.contentDigest())).isTrue();
            assertThat(queries.transitionVersion(appId, published, submitted.status(), submitted.contentDigest())).isTrue();
            assertThat(queries.compareAndSetAppSharedCurrentPublishedVersion(appId, queryId, null, versionId, now)).isTrue();
        });
        var content = exports.exportQueryExact(caller, new NativeMetadataSelection(owner, code, versionId));
        var reference = new NativeInstallationReference(fixture.installationId(), 1, "a".repeat(64));

        assertThat(reuse.prepare(caller, owner, reference, "f".repeat(64), ExchangeResourceType.QUERY,
                content, source, null, null, null, TEST_EXECUTION_FENCE)).isEmpty();
        assertThat(queries.findAppSharedVersion(appId, versionId).orElseThrow().status()).isEqualTo(published.status());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void exactCodeQueryAndTemplateReuseDoesNotCreateNativeVersionsOrReviews(long appId) {
        var fixture = install(appId, 103_000_000L + appId * 10_000, "code_reuse_" + appId);
        var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
        var original = queries.findAppSharedVersion(appId, fixture.versionIds()[0]).orElseThrow();
        var source = exchangeCandidates.findByVersion(owner, ExchangeResourceType.QUERY, original.versionId()).orElseThrow().bindings().dataSource();
        long queryId = IdWorker.getId();
        long queryVersionId = IdWorker.getId();
        long templateId = IdWorker.getId();
        long templateVersionId = IdWorker.getId();
        var now = Instant.now();
        var query = ExchangeQueryVersion.publishedCode(queryVersionId, queryId, 1, original.sql(), original.dataScope(),
                original.dataSourceId(), original.dataSourceVersionId(), original.dataSourceVersionDigest(), original.securityScopeContract(),
                original.parameterSchemaJson(), original.outputSchemaJson(), original.maxRows(), original.queryTimeoutSeconds(), now, CodeVersionExecution.system("test:exchange-code-registration"));
        var template = ExchangeTemplateVersion.publishedCode(templateVersionId, templateId, 1, ExchangeProcessingMode.DIRECT_WRITE,
                null, queryVersionId, null, null, null, "{}", 100, 30, now, CodeVersionExecution.system("test:exchange-code-registration"));
        transactions.executeWithoutResult(status -> {
            queries.saveQuery(appId, new ExchangeQuery(queryId, appId, "code_query_" + appId, MetadataScope.APP, null, null, false, now, now));
            queries.createPublishedCodeVersion(appId, query);
            queries.compareAndSetAppSharedCurrentPublishedVersion(appId, queryId, null, queryVersionId, now);
            queries.updateAppSharedEnabled(appId, queryId, true, now);
            templates.saveTemplate(appId, new ExchangeTemplate(templateId, appId, "code_template_" + appId, ExchangeDirection.EXPORT, MetadataScope.APP, null, null, false, now, now));
            templates.createPublishedCodeVersion(appId, template);
            templates.compareAndSetAppSharedCurrentPublishedVersion(appId, templateId, null, templateVersionId, now);
            templates.updateAppSharedEnabled(appId, templateId, true, now);
        });
        assertThat(jdbc.queryForObject("select count(*) from exchange_query_version_binding where app_id=? and query_version_id=?",
                Long.class, appId, queryVersionId)).isZero();
        var queryContent = exports.exportQueryExact(context(appId), new NativeMetadataSelection(owner, "code_query_" + appId, queryVersionId));
        var queryRef = new NativeInstallationReference(fixture.installationId(), 1, "a".repeat(64));
        var selected = reuse.prepare(context(appId), owner, queryRef, "b".repeat(64), ExchangeResourceType.QUERY,
                queryContent, source, null, null, null, TEST_EXECUTION_FENCE).orElseThrow();
        assertThat(selected.ref().versionId()).isEqualTo(queryVersionId);
        assertThat(reuse.verify(context(appId), selected.ref(), TEST_EXECUTION_FENCE)).isEqualTo(selected);
        var runtime = runtimeBindings.resolve(context(appId), queryRef, queryVersionId);
        assertThat(runtime.configRevisionId()).isEqualTo(source.configurationRevisionId());
        assertThat(runtime.context()).isEqualTo(context(appId));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runtimeBindings.resolve(context(appId),
                new NativeInstallationReference(queryRef.installationId(), 2, queryRef.materialDigest()), queryVersionId))
                .hasMessageContaining("EXCHANGE_INSTALLATION_RUNTIME_QUERY_NOT_INSTALLED");

        transactions.executeWithoutResult(status -> assertThat(reuse.lock(context(appId), selected.ref())).isEqualTo(selected));
        var targetQuery = validation.preparePublishedQueryTarget(context(appId), owner, queryId, queryVersionId, 1L, true, TEST_EXECUTION_FENCE);
        var templateContent = exports.exportTemplateExact(context(appId), new NativeMetadataSelection(owner, "code_template_" + appId, templateVersionId));
        var templateRef = new NativeInstallationReference(fixture.installationId(), 1, "c".repeat(64));
        var selectedTemplate = reuse.prepare(context(appId), owner, templateRef, "d".repeat(64), ExchangeResourceType.TEMPLATE,
                templateContent, null, targetQuery, null, null, TEST_EXECUTION_FENCE).orElseThrow();
        assertThat(reuse.verify(context(appId), selectedTemplate.ref(), TEST_EXECUTION_FENCE)).isEqualTo(selectedTemplate);
        transactions.executeWithoutResult(status -> reuse.lock(context(appId), selectedTemplate.ref()));
        assertThat(queries.findAppSharedVersion(appId, queryVersionId)).contains(query);
        assertThat(templates.findAppSharedVersion(appId, templateVersionId)).contains(template);
        assertThat(jdbc.queryForObject("select count(*) from exchange_installation_candidate where app_id=? and version_id in (?,?)",
                Long.class, appId, queryVersionId, templateVersionId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from exchange_query_version where query_id=?", Long.class, queryId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from exchange_template_version where template_id=?", Long.class, templateId)).isEqualTo(1);
        jdbc.update("update exchange_data_source_config_revision set revoked_at=now() where app_id=? and id=?", appId, source.configurationRevisionId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runtimeBindings.resolve(context(appId), queryRef, queryVersionId))
                .hasMessageContaining("DATA_SOURCE_CONFIG_REVISION_REVOKED");

    }
}
