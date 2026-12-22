package io.saasforge.app.metadatarelease;

import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Independent production assemblies. Coverage grows by actual native families, never fixture contributors. */
@Testcontainers
class TwoEnvironmentAllMetadataPromotionIntegrationTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void actualCacheSourceTravelsOverHttpPreparesPublishesAndRestoresInTwoAppsAndGlobalScope() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            assertThat(fixture.source.bean(io.saasforge.metadatarelease.core.ReleasePromotionService.class)
                    .resourceTypes(fixture.source.access(fixture.source.appId, 1L)))
                    .extracting(type -> type.resourceType()).doesNotHaveDuplicates();
            assertThat(fixture.source.jdbc.queryForObject("select current_database()", String.class))
                    .isEqualTo(SOURCE.getDatabaseName());
            assertThat(fixture.source.baseUri()).isNotEqualTo(fixture.target.baseUri());
            for (MetadataScope scope : List.of(MetadataScope.APP, MetadataScope.GLOBAL)) {
                for (int app : scope == MetadataScope.APP ? List.of(0, 1) : List.of(0)) {
                    long sourceApp = app == 0 ? fixture.source.appId : fixture.source.otherAppId;
                    long targetApp = app == 0 ? fixture.target.appId : fixture.target.otherAppId;
                    var sourceCaller = fixture.source.caller(sourceApp, 1L);
                    String scene = "metadata-version-content";
                    var defaultPolicy = fixture.source.bean(CacheSceneRegistry.class).require(scene).defaultPolicy();
                    var imported = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(7 + app), defaultPolicy.redisTtl(),
                            Duration.ZERO, 500, 1_000_000, 10_000, false);
                    var management = fixture.source.bean(CachePolicyManagementService.class);
                    var saved = management.save(sourceCaller, new CachePolicyMutation(scope, scene, imported, 0));
                    management.publish(sourceCaller, scope, scene, saved.metadataRevisionId(), saved.metadataRevisionId().toString());
                    var key = new ArtifactKey("CACHE_POLICY", scope.name(), scope == MetadataScope.GLOBAL ? null : sourceCaller.appCode(), null, scene);
                    var promotion = fixture.promote(List.of(new ExportRequest(key, saved.metadataRevisionId(), "cache")),
                            "cache-native:" + scope + ":" + app, sourceApp, targetApp);
                    assertThat(fixture.target.prepare(promotion.targetInstallationId(), targetApp)).isEqualTo(InstallationState.READY);
                    assertThat(fixture.target.jdbc.queryForList("select requested_execution_reference from metadata_installation_material"
                            + " where app_id=? and installation_id=?", String.class, targetApp, promotion.targetInstallationId()))
                            .containsExactly((String) null);
                    assertThat(fixture.target.jdbc.queryForList("select local_resource_id from metadata_release_set_member "
                            + "where app_id=? and release_set_id in (select id from metadata_release_set where app_id=? and installation_id=?)",
                            Long.class, targetApp, targetApp, promotion.targetInstallationId())).containsExactly((Long) null);
                    Long priorSelection = fixture.target.bean(CachePolicyRepository.class).findPublication(
                            scope == MetadataScope.GLOBAL ? CachePolicyScope.global() : CachePolicyScope.app(targetApp), scene)
                            .map(io.saasforge.cache.core.CachePolicyPublication::publishedRevisionId).orElse(null);
                    var application = fixture.target.apply(promotion.targetInstallationId(), "cache-native-apply:" + scope + ":" + app, targetApp);
                    var selected = application.items().getFirst().nativeVersion().versionId();
                    assertThat(selected).isPositive().isNotEqualTo(saved.metadataRevisionId());
                    var runtimeScope = scope == MetadataScope.GLOBAL ? CacheDataScope.global() : CacheDataScope.app(targetApp);
                    assertThat(fixture.target.bean(CachePolicyRepository.class)
                            .findPublication(scope == MetadataScope.GLOBAL ? CachePolicyScope.global() : CachePolicyScope.app(targetApp), scene))
                            .get().satisfies(head -> assertThat(head.publishedRevisionId()).isEqualTo(selected));
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                            assertThat(fixture.target.bean(CachePolicyResolver.class).resolve(scene, runtimeScope).policy()).isEqualTo(imported));
                    if (scope == MetadataScope.APP && app == 0)
                        inheritedGlobalChangeAfterTheOutsideCheckRejectsTheWholeRestore(fixture.target, application, targetApp, scene, imported, defaultPolicy);
                    fixture.target.restore(application, "cache-native-restore:" + scope + ":" + app, targetApp);
                    assertThat(fixture.target.bean(CachePolicyRepository.class)
                            .findPublication(scope == MetadataScope.GLOBAL ? CachePolicyScope.global() : CachePolicyScope.app(targetApp), scene))
                            .get().satisfies(head -> assertThat(head.publishedRevisionId()).isEqualTo(priorSelection));
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                            assertThat(fixture.target.bean(CachePolicyResolver.class).resolve(scene, runtimeScope).policy()).isEqualTo(defaultPolicy));
                    assertThat(fixture.source.bean(CachePolicyResolver.class).resolve(scene,
                            scope == MetadataScope.GLOBAL ? CacheDataScope.global() : CacheDataScope.app(sourceApp)).policy()).isEqualTo(imported);
                    assertThat(fixture.target.jdbc.queryForObject("select count(*) from audit_log where resource_type like 'METADATA_RELEASE%' and source_app_id=?", Long.class, targetApp)).isZero();
                }
            }
        }
    }

    private static void inheritedGlobalChangeAfterTheOutsideCheckRejectsTheWholeRestore(
            TwoEnvironmentMetadataReleaseFixture.Environment environment,
            io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt application,
            long app, String scene, CachePolicy override, CachePolicy defaultPolicy) {
        var firstInherited = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(17), defaultPolicy.redisTtl(),
                Duration.ZERO, 500, 1_000_000, 10_000, false);
        var changedInherited = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(23), defaultPolicy.redisTtl(),
                Duration.ZERO, 500, 1_000_000, 10_000, false);
        publishGlobal(environment, app, scene, firstInherited);
        var repository = org.mockito.Mockito.spy(environment.bean(io.saasforge.metadatarelease.port.MetadataApplicationRepository.class));
        var service = new io.saasforge.metadatarelease.core.application.MetadataApplicationService(
                new io.saasforge.metadatarelease.core.application.MetadataApplicationRegistry(List.copyOf(
                        environment.context.getBeansOfType(io.saasforge.metadatarelease.port.MetadataApplicationContributor.class).values())),
                environment.bean(io.saasforge.metadatarelease.port.ReleaseInstallationRepository.class),
                environment.bean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class), repository,
                environment.bean(io.saasforge.metadatarelease.port.MetadataApplicationRoutePort.class),
                environment.bean(io.saasforge.metadatarelease.port.MetadataApplicationUsagePort.class),
                new io.saasforge.metadatarelease.core.application.MetadataApplicationDigest(),
                environment.bean(org.springframework.transaction.PlatformTransactionManager.class),
                environment.bean(java.time.Clock.class), com.baomidou.mybatisplus.core.toolkit.IdWorker::getId,
                environment.bean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class));
        var caller = environment.access(app, 1L);
        var preview = service.previewRevert(caller, application.id());
        var impact = io.saasforge.metadatarelease.core.application.MetadataApplicationModels.runtimeImpact(preview, application.items().getFirst().plan().source());
        assertThat(impact.effects()).filteredOn(effect -> effect.field() == io.saasforge.metadatarelease.core.application.RuntimeImpact.Field.CACHE_LOCAL_TTL_MILLIS)
                .singleElement().satisfies(effect -> {
                    assertThat(effect.before()).isEqualTo(new io.saasforge.metadatarelease.core.application.RuntimeImpact.MillisecondsValue(Long.toString(override.localTtl().toMillis())));
                    assertThat(effect.proposed()).isEqualTo(new io.saasforge.metadatarelease.core.application.RuntimeImpact.MillisecondsValue("17000"));
                });
        long receipts = environment.jdbc.queryForObject("select count(*) from metadata_release_application where app_id=?", Long.class, app);
        long ownRestores = environment.jdbc.queryForObject("select count(*) from metadata_installation_selection_action where entry_app_id=? and action='RESTORE'", Long.class, app);
        var changed = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            if (changed.compareAndSet(false, true)) java.util.concurrent.CompletableFuture.runAsync(() ->
                    publishGlobal(environment, app, scene, changedInherited)).get(10, java.util.concurrent.TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(repository).lockInstallation(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(application.installationId()));
        var confirm = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm(preview.id(), preview.digest(),
                "cache-inheritance-race:" + app, "Restore exact inherited policy", java.util.Set.of());
        assertThatThrownBy(() -> service.revert(caller, application.id(), confirm)).hasMessageContaining("RUNTIME_IMPACT_CHANGED");
        assertThat(changed).isTrue();
        assertThat(environment.bean(CachePolicyRepository.class).findApp(app, scene).orElseThrow().policy()).isEqualTo(override);
        assertThat(environment.bean(CachePolicyRepository.class).findGlobal(scene).orElseThrow().policy()).isEqualTo(changedInherited);
        assertThat(environment.jdbc.queryForObject("select count(*) from metadata_release_application where app_id=?", Long.class, app)).isEqualTo(receipts);
        assertThat(environment.jdbc.queryForObject("select count(*) from metadata_installation_selection_action where entry_app_id=? and action='RESTORE'", Long.class, app)).isEqualTo(ownRestores);
        publishGlobal(environment, app, scene, defaultPolicy);
    }

    private static void publishGlobal(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, String scene, CachePolicy policy) {
        environment.transactions.executeWithoutResult(status -> {
            var service = environment.bean(CachePolicyManagementService.class);
            var repository = environment.bean(CachePolicyRepository.class);
            long version = repository.findPublication(CachePolicyScope.global(), scene).map(io.saasforge.cache.core.CachePolicyPublication::versionNo).orElse(0L);
            var saved = service.save(environment.caller(app, 1L), new CachePolicyMutation(MetadataScope.GLOBAL, scene, policy, version));
            service.publish(environment.caller(app, 1L), MetadataScope.GLOBAL, scene, saved.metadataRevisionId(), saved.metadataRevisionId().toString());
        });
    }
}
