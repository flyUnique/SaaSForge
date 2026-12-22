package io.saasforge.cache.adapter.persistence.mybatis;

import io.saasforge.cache.application.CachePolicyChangeNotifier;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.application.RegisteredCachePolicyGlobalDefault;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.CLOCK;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.POLICY;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.SCENE;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.jdbc;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.repository;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.service;
import static io.saasforge.cache.adapter.persistence.mybatis.CachePolicyTransactionPostgresTest.tx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CachePolicyInstallationTest {
    private final AtomicInteger refreshes = new AtomicInteger();
    private final AtomicInteger peerNotifications = new AtomicInteger();
    private CachePolicyInstallationService installations;
    private CacheSceneRegistry scenes;
    private MetadataOwnerAuthorizationPort ownership;
    private final CachePolicy imported = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(25), Duration.ofSeconds(90),
            Duration.ZERO, 250, 900000, 700, false);

    @BeforeAll static void start() throws Exception {
        CachePolicyTransactionPostgresTest.POSTGRES.start();
        CachePolicyTransactionPostgresTest.setup();
    }
    @AfterAll static void stop() { CachePolicyTransactionPostgresTest.POSTGRES.stop(); }
    @BeforeEach void reset() {
        jdbc.execute("truncate message_rule_installation_status, metadata_installation_selection_action, metadata_publication_action, metadata_publication_head, cache_policy, cache_policy_scope_revision, metadata_resource_revision, metadata_resource_head cascade");
        var registered = new CacheSceneDefinition<>(SCENE.code(), SCENE.allowedModes(), SCENE.codecVersion(),
                SCENE.keyEncoder(), SCENE.valueCodec(), SCENE.allowNegative(), SCENE.maximumTtl(), SCENE.maximumEntries(),
                SCENE.maximumWeightBytes(), SCENE.maximumEntryBytes(), POLICY, SCENE.exactReadOnlyContent());
        scenes = new CacheSceneRegistry(List.of(registered));
        ownership = mock(MetadataOwnerAuthorizationPort.class);
        when(ownership.requireAllowed(any(), any(), anyString())).thenAnswer(invocation -> {
            SecurityContext caller = invocation.getArgument(0);
            NativeMetadataOwner owner = invocation.getArgument(1);
            if (owner.appId() != null && !owner.appId().equals(caller.appId())) throw new IllegalArgumentException("WRONG_APP");
            return new MetadataOwnerAuthorizationPort.Authorization(owner, null, false);
        });
        installations = new CachePolicyInstallationService(repository, CachePolicyTransactionPostgresTest.versions,
                CachePolicyTransactionPostgresTest.heads, ownership, scenes,
                new RegisteredCachePolicyGlobalDefault(scenes, repository, ownership, false), CLOCK, false,
                new CachePolicyChangeNotifier(refreshes::incrementAndGet, peerNotifications::incrementAndGet));
    }

    @Test void preparationIsLosslessAndDoesNotCreateAuthorHistoryOrRuntimeState() {
        var prepared = prepare(2L, "APP");
        assertThat(prepared.policy()).isEqualTo(imported);
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isZero();
        assertThat(repository.findApp(2L, SCENE.code())).isEmpty();
        assertThat(repository.scanPlatformRevisions(10)).isEmpty();
        assertThatThrownBy(() -> installations.prepare(context(2L), new NativeMetadataOwner(MetadataScope.APP, 3L, null),
                reference(2L), SCENE.code(), imported)).hasMessageContaining("WRONG_APP");
    }

    @Test void restoringAbsentAppOverrideKeepsDefaultLocalPolicyAndRetainedEmptyHead() {
        for (long app : List.of(2L, 3L)) {
            var prepared = prepare(app, "APP");
            var initial = installations.inspect(context(app), prepared);
            var published = tx.execute(status -> installations.publish(context(app), prepared, initial));
            assertThat(repository.findApp(app, SCENE.code()).orElseThrow().policy()).isEqualTo(imported);
            var restored = tx.execute(status -> installations.restore(context(app), published, published.after()));
            assertThat(restored.publication().publishedRevisionId()).isNull();
            assertThat(restored.publication().empty()).isTrue();
            assertThat(repository.findApp(app, SCENE.code())).isEmpty();
            assertThat(scenes.defaultPolicy(SCENE.code()).mode()).isEqualTo(CacheMode.LOCAL);
            assertThat(service.list(context(app), MetadataScope.APP)).isEmpty();
            var nextDraft = tx.execute(status -> service.save(context(app), new CachePolicyMutation(MetadataScope.APP,
                    SCENE.code(), POLICY, restored.publication().versionNo())));
            assertThat(nextDraft.metadataRevisionId()).isPositive();
        }
        assertThat(refreshes.get()).isEqualTo(4);
        assertThat(peerNotifications.get()).isEqualTo(4);
    }

    @Test void publicationAndExactRestorationKeepTheActualAuthoredDraftAcrossApps() {
        for (long app : List.of(2L, 3L)) {
            var first = tx.execute(status -> service.save(context(app), new CachePolicyMutation(MetadataScope.APP, SCENE.code(), POLICY, 0)));
            var original = tx.execute(status -> service.publish(context(app), MetadataScope.APP, SCENE.code(),
                    first.metadataRevisionId(), first.metadataRevisionId().toString()));
            var authored = tx.execute(status -> service.save(context(app), new CachePolicyMutation(MetadataScope.APP,
                    SCENE.code(), POLICY, original.policyVersion())));
            var prepared = prepare(app, "APP");
            var baseline = installations.inspect(context(app), prepared);
            var published = tx.execute(status -> installations.publish(context(app), prepared, baseline));
            assertThat(published.after().publication().draftRevisionId()).isEqualTo(authored.metadataRevisionId());
            assertThat(CachePolicyTransactionPostgresTest.versions.restoreSource(context(app), CachePolicyScope.app(app),
                    SCENE.code(), published.revisionId())).isEqualTo(imported);
            var restored = tx.execute(status -> installations.restore(context(app), published, published.after()));
            assertThat(restored.publication().draftRevisionId()).isEqualTo(authored.metadataRevisionId());
            assertThat(restored.publication().publishedRevisionId()).isEqualTo(first.metadataRevisionId());
            assertThat(repository.findApp(app, SCENE.code()).orElseThrow().policy()).isEqualTo(POLICY);
            assertThatThrownBy(() -> tx.execute(status -> installations.restore(context(app), published, published.after())))
                    .isInstanceOf(ApplicationException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("select count(*) from metadata_installation_selection_action", Long.class)).isEqualTo(4);
    }

    @Test void failedNativeActionRollsBackContentRuntimeSelectionAndNodeNotification() {
        var prepared = prepare(2L, "APP");
        var baseline = installations.inspect(context(2L), prepared);
        jdbc.execute("alter table metadata_installation_selection_action add constraint test_cache_installation_failure check (acted_by <> 42)");
        try {
            assertThatThrownBy(() -> tx.execute(status -> installations.publish(context(2L), prepared, baseline))).isInstanceOf(RuntimeException.class);
            assertThat(repository.findApp(2L, SCENE.code())).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isZero();
            assertThat(repository.findPublication(CachePolicyScope.app(2L), SCENE.code())).isEmpty();
            assertThat(repository.scanPlatformRevisions(10)).isEmpty();
            assertThat(refreshes.get()).isZero();
            assertThat(peerNotifications.get()).isZero();
        } finally { jdbc.execute("alter table metadata_installation_selection_action drop constraint test_cache_installation_failure"); }
    }

    @Test void globalDefaultRestorationUsesTheRegisteredNativeDefaultAndMissingDefaultBlocks() {
        var prepared = prepare(2L, "GLOBAL");
        var baseline = installations.inspect(context(2L), prepared);
        var published = tx.execute(status -> installations.publish(context(2L), prepared, baseline));
        tx.execute(status -> installations.restore(context(2L), published, published.after()));
        assertThat(repository.findGlobal(SCENE.code())).isEmpty();
        assertThat(scenes.defaultPolicy(SCENE.code())).isEqualTo(POLICY);
        var unavailable = new RegisteredCachePolicyGlobalDefault(new CacheSceneRegistry(List.of()), repository, ownership, false);
        assertThatThrownBy(() -> unavailable.requireLegalDefault(context(2L), SCENE.code())).hasMessageContaining("Unregistered cache scene");
    }

    @Test void registeredOffDefaultIsAValidExplicitGlobalDefaultWithoutAllocatingCacheBudgets() {
        var defaults = new RegisteredCachePolicyGlobalDefault(new CacheSceneRegistry(List.of(SCENE)), repository, ownership, false);
        assertThat(defaults.requireLegalDefault(context(2L), SCENE.code())).isEqualTo(SCENE.defaultPolicy());
    }

    @Test void publicationReceiptUsesActualDatabaseTimestampPrecisionForLaterCasAndRestoration() {
        var fixed = java.time.Clock.fixed(java.time.Instant.parse("2026-10-05T00:00:00.123456789Z"), java.time.ZoneOffset.UTC);
        installations = new CachePolicyInstallationService(repository, CachePolicyTransactionPostgresTest.versions,
                CachePolicyTransactionPostgresTest.heads, ownership, scenes, new RegisteredCachePolicyGlobalDefault(scenes, repository, ownership, false), fixed, false,
                new CachePolicyChangeNotifier(refreshes::incrementAndGet, peerNotifications::incrementAndGet));
        var prepared = prepare(2L, "APP");
        var before = installations.inspect(context(2L), prepared);
        var published = tx.execute(status -> installations.publish(context(2L), prepared, before));
        assertThat(published.after()).isEqualTo(installations.inspect(context(2L), prepared));
        var restored = tx.execute(status -> installations.restore(context(2L), published, published.after()));
        assertThat(restored).isEqualTo(installations.inspect(context(2L), prepared));
    }

    @Test void installationAfterPublishedDeletionUsesTheActualAuthorHistoryAndRestoresDeletion() {
        var first = tx.execute(status -> service.save(context(2L), new CachePolicyMutation(MetadataScope.APP, SCENE.code(), POLICY, 0)));
        var initial = tx.execute(status -> service.publish(context(2L), MetadataScope.APP, SCENE.code(), first.metadataRevisionId(), first.metadataRevisionId().toString()));
        var draftDeletion = tx.execute(status -> service.removeOverride(context(2L), SCENE.code(), initial.policyVersion()));
        tx.execute(status -> service.publish(context(2L), MetadataScope.APP, SCENE.code(), draftDeletion.metadataRevisionId(), draftDeletion.metadataRevisionId().toString()));
        var prepared = prepare(2L, "APP");
        var before = installations.inspect(context(2L), prepared);
        var published = tx.execute(status -> installations.publish(context(2L), prepared, before));
        assertThat(repository.findApp(2L, SCENE.code()).orElseThrow().policy()).isEqualTo(imported);
        tx.execute(status -> installations.restore(context(2L), published, published.after()));
        assertThat(repository.findApp(2L, SCENE.code())).isEmpty();
        assertThat(repository.findPublication(CachePolicyScope.app(2L), SCENE.code()).orElseThrow().publishedRevisionId()).isEqualTo(draftDeletion.metadataRevisionId());
    }

    private CachePolicyInstallationService.Prepared prepare(long app, String scope) {
        return installations.prepare(context(app), new NativeMetadataOwner(MetadataScope.valueOf(scope), scope.equals("GLOBAL") ? null : app, null),
                reference(app), SCENE.code(), imported);
    }

    @Test void exportRequiresActualPublishedHistoryAndRetainsTheWithdrawnInstallationFact() {
        var staged = tx.execute(status -> service.save(context(2L), new CachePolicyMutation(MetadataScope.APP, SCENE.code(), POLICY, 0)));
        var owner = new NativeMetadataOwner(MetadataScope.APP, 2L, null);
        assertThatThrownBy(() -> installations.export(context(2L), owner, SCENE.code(), staged.metadataRevisionId()))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("CACHE_POLICY_NOT_PUBLISHED");
        var prepared = prepare(2L, "APP");
        var before = installations.inspect(context(2L), prepared);
        var published = tx.execute(status -> installations.publish(context(2L), prepared, before));
        tx.execute(status -> installations.restore(context(2L), published, published.after()));
        assertThat(installations.export(context(2L), owner, SCENE.code(), published.revisionId())).isEqualTo(imported);
    }
    private static NativeInstallationReference reference(long app) { return new NativeInstallationReference(9000L + app, 1, "c".repeat(64)); }
    private static SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(9L, "t", "PLATFORM", "Tenant", 1), new AppContext(app, "app-" + app, "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of("SUPER_ADMIN"),
                Set.of("cache:policy:read", "cache:policy:write", "cache:policy:restore"), List.of(), "test");
    }
}
