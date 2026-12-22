package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ImportAutoConfiguration(io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration.class)
@Import(AgentReleaseOwnedApplicationPostgresTest.ResourceFixture.class)
class AgentReleaseOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentReleaseInstallationService service;
    @Autowired io.saasforge.agent.port.metadata.AgentDefinitionRepository definitions;
    @Autowired io.saasforge.agent.port.metadata.AgentDefinitionRepository nativeDefinitions;
    @Autowired io.saasforge.agent.port.metadata.AgentReleaseRepository nativeReleases;
    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void nativePublicationExactSourceAndNoneRestorePreserveRealHistory(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var before = service.inspect(original, owner, definition.code());
        long count = jdbc.queryForObject("select count(*) from agent_release", Long.class);
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        assertThat(jdbc.queryForObject("select count(*) from agent_release", Long.class)).isEqualTo(count);
        var resumed = transactions.execute(status -> service.resume(original, owner, prepared.reference(), definition, prepared.resources()));
        assertThat(resumed).isEqualTo(prepared);
        var installed = transactions.execute(status -> service.publish(original, resumed, before, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(installed.release().content()).isEqualTo(definition.content());
        assertThat(installed.release().publishedBy()).isEqualTo(original.actor().actorId());
        assertThat(installed.release().scope().tenantId()).isEqualTo(owner.tenantId());
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().id()).isEqualTo(installed.release().id());
        assertThat(service.exportVersion(original, owner, definition.code(), 1).release().id()).isEqualTo(installed.release().id());
        assertThatThrownBy(() -> service.export(original, owner, definition.code(), 1L)).isInstanceOf(RuntimeException.class);
        long foreignApp = owner.appId() == 1L ? 2L : 1L;
        assertThatThrownBy(() -> service.export(context(foreignApp), new NativeMetadataOwner(owner.scope(), foreignApp, owner.tenantId()),
                definition.code(), installed.release().id())).isInstanceOf(RuntimeException.class);
        var restoration = service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.release().id(), installed.after(), restoration));
        var exactScope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        assertThat(definitions.findExactById(exactScope, restored.root().id())).contains(restored.root());
        assertThat(definitions.findExactById(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId() == 1L ? 2L : 1L, owner.tenantId()), restored.root().id())).isEmpty();
        assertThat(service.projection(restored)).isNull();
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().status()).isEqualTo(AgentReleaseStatus.RETIRED);
        assertThatThrownBy(() -> jdbc.update("insert into agent_alias(id,app_id,tenant_id,definition_id,alias_code,release_id,status,created_by,created_at,updated_by,updated_at,version_no) values(?,?,?,?,?,?,'ACTIVE',?,now(),?,now(),0)",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), owner.appId(), owner.tenantId(), installed.after().root().id(), "late", installed.release().id(),
                original.actor().actorId(), original.actor().actorId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, installed.release().id(), restored, restoration)))
                .isInstanceOf(RuntimeException.class);
        var next = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        assertThat(transactions.execute(status -> service.publish(original, next, restored, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT)).release().releaseNo()).isEqualTo(2);
    }
    @ParameterizedTest @MethodSource("owners")
    void previousContentRestoresAsNewPublicationWithoutAliasChanges(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var first = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed1 = transactions.execute(status -> service.publish(original, first, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var desired = new AgentReleaseInstallationService.Definition(definition.code(), "Changed name", "Changed description", definition.content(), List.of(), List.of());
        var second = service.prepare(original, owner, reference(), desired, access(original.appId()).requireExecutionFence());
        var installed2 = transactions.execute(status -> service.publish(original, second, installed1.after(), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var prior = service.installationBeforeProjection(original, second, installed2.release().id());
        var restoration = service.prepareRestoration(original, second, installed2.release().id(), installed2.after(), prior, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, second, installed2.release().id(), installed2.after(), restoration));
        assertThat(service.projection(restored)).isEqualTo(definition);
        assertThat(service.exportVersion(original, owner, definition.code(), 3).release().id()).isNotEqualTo(installed1.release().id());
        assertThat(service.export(original, owner, definition.code(), installed2.release().id()).release().status()).isEqualTo(AgentReleaseStatus.RETIRED);
        assertThat(jdbc.queryForObject("select count(*) from agent_alias where definition_id=?", Long.class, restored.root().id())).isZero();
    }
    @ParameterizedTest @MethodSource("owners")
    void publishingAReplacementRetainsPinnedAliasAndTheOriginalActiveVersion(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var first = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        long aliasId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        jdbc.update("insert into agent_alias(id,app_id,tenant_id,definition_id,alias_code,release_id,status,created_by,created_at,updated_by,updated_at,version_no) values(?,?,?,?,?,?,'ACTIVE',?,now(),?,now(),0)",
                aliasId, owner.appId(), owner.tenantId(), first.after().root().id(), "pinned", first.release().id(), original.actor().actorId(), original.actor().actorId());
        var secondPreparation = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var second = transactions.execute(status -> service.publish(original, secondPreparation, first.after(), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(jdbc.queryForObject("select release_id from agent_alias where id=?", Long.class, aliasId)).isEqualTo(first.release().id());
        assertThat(service.export(original, owner, definition.code(), first.release().id()).release().status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(second.after().selected().id()).isEqualTo(second.release().id());
        assertThat(second.release().releaseNo()).isEqualTo(2);
    }
    @ParameterizedTest @MethodSource("owners")
    void publishedNativeContentCannotBeChangedOrDeleted(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition(); var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThatThrownBy(() -> jdbc.update("update agent_release set content_hash=? where id=?", "f".repeat(64), installed.release().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from agent_release where id=?", installed.release().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void nativeContentRoundTripPreservesExactOwnerAndRejectsUnregisteredDependencies(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition(); var content = definition.content();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        var now = java.time.Instant.now();
        var root = io.saasforge.agent.core.definition.AgentDefinition.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope,
                definition.code(), definition.name(), definition.description(), original.actor().actorId(), now);
        var staged = io.saasforge.agent.core.definition.AgentRelease.stage(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope, root.id(), 1,
                content, List.of(), List.of(), "native-content-storage", "a".repeat(64), original.actor().actorId(), now);
        transactions.executeWithoutResult(status -> {
            nativeDefinitions.insert(root);
            nativeDefinitions.advanceReleaseSequence(scope, root.id(), root.versionNo(), root.lastReleaseNo(), now).orElseThrow();
            nativeReleases.insert(staged);
        });
        assertThat(nativeReleases.findExactHistory(scope, root.id(), staged.id()).orElseThrow().content()).isEqualTo(content);
        assertThatThrownBy(() -> jdbc.update("insert into agent_release_capability(id,app_id,tenant_id,agent_release_id,capability_version_id,sort_no,created_at,updated_at) values(?,?,?,?,?,0,now(),now())",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope.appId(), scope.tenantId(), staged.id(), com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into agent_release_skill(id,app_id,tenant_id,agent_release_id,skill_release_id,skill_code,skill_release_no,skill_content_hash,sort_no,created_at,updated_at) values(?,?,?,?,?,'unknown',1,?,0,now(),now())",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope.appId(), scope.tenantId(), staged.id(), com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), "a".repeat(64)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs = {1L, 2L})
    void noneRestorationRestoresOrdinaryAppInheritance(long appId) {
        var original = context(appId); var definition = definition();
        var appOwner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
        var first = service.prepare(original, appOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var app = transactions.execute(status -> service.publish(original, first, service.inspect(original, appOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var tenantOwner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var second = service.prepare(original, tenantOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var tenant = transactions.execute(status -> service.publish(original, second, service.inspect(original, tenantOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, second, tenant.release().id(), tenant.after(), null, access(original.appId()).requireExecutionFence());
        transactions.execute(status -> service.restore(original, second, tenant.release().id(), tenant.after(), plan));
        var access = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(appId, 1L);
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), definition.code()).orElseThrow().id()).isEqualTo(app.after().root().id());
        assertThat(service.inspect(original, tenantOwner, definition.code()).history().maxOrdinal()).isEqualTo(1);
        var next = service.prepare(original, tenantOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var recreated = transactions.execute(status -> service.publish(original, next, service.inspect(original, tenantOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(recreated.release().scope().tenantId()).isEqualTo(1L);
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), definition.code()).orElseThrow().id()).isEqualTo(tenant.after().root().id());
    }
    @ParameterizedTest @MethodSource("owners")
    void noneRestorationPreservesUnpublishedAuthorPresentation(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        var author = io.saasforge.agent.core.definition.AgentDefinition.create(id, scope, definition.code(), "Author name", "Author description", original.actor().actorId(), java.time.Instant.EPOCH);
        transactions.execute(status -> { definitions.insert(author); return null; });
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.release().id(), installed.after(), plan));
        assertThat(restored.root().name()).isEqualTo("Author name");
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), definition.code()).orElseThrow().id()).isEqualTo(author.id());
        var actionId = jdbc.queryForObject("select id from metadata_native_installation_action where resource_type=? and native_version_id=? and action='RESTORE'", Long.class,
                "AGENT_RELEASE", installed.release().id());
        assertThatThrownBy(() -> jdbc.update("update metadata_native_installation_action set actor_id=999 where id=?", actionId))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from metadata_native_installation_action where id=?", actionId))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void disabledParentKeepsAuditedExactSourceButCannotPublishOrRestore(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        jdbc.update("update agent_definition set status='DISABLED',updated_by=?,updated_at=now(),version_no=version_no+1 where id=?",
                original.actor().actorId(), installed.after().root().id());
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().id()).isEqualTo(installed.release().id());
        assertThatThrownBy(() -> service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.prepareRestoration(original, prepared, installed.release().id(),
                service.inspect(original, owner, definition.code()), null, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void liveAliasPreventsAutomaticRestorationWithoutChangingThePublication(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var aliasId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        jdbc.update("insert into agent_alias(id,app_id,tenant_id,definition_id,alias_code,release_id,status,created_by,created_at,updated_by,updated_at,version_no) values(?,?,?,?,?,?,'ACTIVE',?,now(),?,now(),0)",
                aliasId, owner.appId(), owner.tenantId(), installed.after().root().id(), "live", installed.release().id(), original.actor().actorId(), original.actor().actorId());
        assertThatThrownBy(() -> service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence()))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("REFERENCED");
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select release_id from agent_alias where id=?", Long.class, aliasId)).isEqualTo(installed.release().id());
    }
    @ParameterizedTest @MethodSource("owners")
    void concurrentAliasBindingWaitsForNativeRestorationAndRejectsTheRetiredVersion(NativeMetadataOwner owner) throws Exception {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var aliasId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<Integer>>();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.execute(status -> {
                service.lock(original, prepared);
                pending.set(executor.submit(() -> jdbc.update("insert into agent_alias(id,app_id,tenant_id,definition_id,alias_code,release_id,status,created_by,created_at,updated_by,updated_at,version_no) values(?,?,?,?,?,?,'ACTIVE',?,now(),?,now(),0)",
                        aliasId, owner.appId(), owner.tenantId(), installed.after().root().id(), "concurrent", installed.release().id(), original.actor().actorId(), original.actor().actorId())));
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(3)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "select exists(select 1 from pg_stat_activity where datname=current_database() and wait_event_type='Lock' and query like 'insert into agent_alias%')", Boolean.class)));
                assertThat(pending.get().isDone()).isFalse();
                return service.restore(original, prepared, installed.release().id(), installed.after(), plan);
            });
            assertThatThrownBy(() -> pending.get().get(3, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class).hasCauseInstanceOf(org.springframework.dao.DataAccessException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from agent_alias where id=?", Long.class, aliasId)).isZero();
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().status()).isEqualTo(AgentReleaseStatus.RETIRED);
    }
    @ParameterizedTest @MethodSource("owners")
    void portableSourceUsesExactNativeVersionAndExplicitModelContract(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var profiles = org.mockito.Mockito.mock(io.saasforge.ai.port.AiModelProfileRegistry.class);
        org.mockito.Mockito.when(profiles.resolve(owner.appId(), "planner-safe")).thenReturn(new io.saasforge.ai.core.AiModelProfile("planner-safe", "test-provider", "controlled", 4096, 1024));
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter(service,
                nativeCapabilities, nativeSkills, skillExporter, capabilityExporter, authentication, profiles, modelCompatibility,
                avatarFiles, new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
        var access = access(owner.appId());
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_RELEASE", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", definition.code());
        var artifact = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, installed.release().id(), "release-source"));
        assertThat(artifact.ref().version()).isEqualTo("1");
        assertThat(artifact.payloadJson()).doesNotContain("planner-safe", installed.release().id().toString(), installed.after().root().id().toString());
        assertThat(artifact.environmentRequirements()).anySatisfy(requirement -> {
            assertThat(requirement.logicalKey()).isEqualTo(io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(artifact.ref(), "agent.release.model"));
            assertThat(requirement.contractJson()).contains("NATIVE_TOOL_CALLING", "STRUCTURED_OUTPUT", "minimumInputTokens");
        });
        assertThat(exporter.exportDependency(access, artifact.ref())).isEqualTo(artifact);
        assertThatThrownBy(() -> exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, 1L, "release-source"))).isInstanceOf(RuntimeException.class);
        long otherApp = owner.appId() == 1L ? 2L : 1L;
        var other = access(otherApp); var wrongKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_RELEASE", owner.scope().name(), other.appCode(), key.tenantCode(), definition.code());
        assertThatThrownBy(() -> exporter.export(other, new io.saasforge.metadatarelease.core.model.ExportRequest(wrongKey, installed.release().id(), "release-source"))).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verifyNoInteractions(avatarFiles, skillExporter, capabilityExporter);
    }
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository nativeCapabilities;
    @Autowired io.saasforge.agent.port.metadata.AgentSkillReleaseRepository nativeSkills;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired AgentModelProfileCompatibilityPort modelCompatibility;
    private final io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter skillExporter = org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter.class);
    private final io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter capabilityExporter = org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter.class);
    private final io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort avatarFiles = org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort.class);

    static AgentReleaseInstallationService.Definition definition() {
        return new AgentReleaseInstallationService.Definition("portable_" + java.util.UUID.randomUUID().toString().replace("-", ""), "Portable Agent", "description", content(), List.of(), List.of());
    }
    private static NativeInstallationReference reference() {
        return new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, "a".repeat(64));
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class ResourceFixture {
        @Bean io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort controlledSourceFiles() {
            var port = org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.class);
            org.mockito.Mockito.when(port.inspect(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn("f".repeat(64));
            org.mockito.Mockito.when(port.lock(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn("f".repeat(64));
            return port;
        }

        @Bean AgentModelProfileCompatibilityPort fixtureModelCompatibility() {
            return (original, code, required) -> {
                var capabilities = Set.of(io.saasforge.ai.port.AiProviderCapability.MULTI_MESSAGE,
                        io.saasforge.ai.port.AiProviderCapability.NATIVE_TOOL_CALLING,
                        io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT);
                if (!"planner-safe".equals(code) || !capabilities.containsAll(required))
                    throw new IllegalArgumentException("Static native model fixture does not support the request");
            };
        }
        @Bean io.saasforge.agent.core.definition.AgentReleaseValidator fixtureReleaseValidator(io.saasforge.agent.core.policy.PlatformHardPolicy limits) {
            return new io.saasforge.agent.core.definition.AgentReleaseValidator(limits,
                    new io.saasforge.ai.port.AiInvocationRetentionPolicy(Duration.ofDays(30)));
        }
        @Bean AgentReleaseResourcePort resources() {
            return new AgentReleaseResourcePort() {
                public Evidence inspect(io.saasforge.security.SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content) {
                    if (!"planner-safe".equals(content.modelProfileCode()))
                        throw new IllegalArgumentException("Controlled native fixture has no matching model deployment");
                    return new Evidence(AgentReleaseInstallationService.digest(content));
                }
                public Evidence lock(io.saasforge.security.SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content) {
                    return inspect(original, owner, content);
                }
            };
        }
    }
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired java.time.Clock clock;
    @ParameterizedTest @MethodSource("owners")
    void portableReleaseReusesItsExactCurrentBodyWithoutPublicationOrWithdrawal(NativeMetadataOwner owner) throws Exception {
        var access = access(owner.appId()); var original = access.securityContext(); var definition = definition();
        var firstReady = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var source = transactions.execute(status -> service.publish(original, firstReady, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter.class);
        var content = io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent.from(source.prepared().definition(), Map.of(), Map.of(), null);
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_RELEASE", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", definition.code());
        var requirements = new java.util.ArrayList<io.saasforge.metadatarelease.core.model.EnvironmentRequirement>();
        requirements.add(new io.saasforge.metadatarelease.core.model.EnvironmentRequirement("agent.release.model", "MODEL_PROFILE", json.canonicalJson(Map.of("schemaVersion", 1)), json.digestValue(Map.of("schemaVersion", 1))));
        if (owner.tenantId() != null) requirements.add(io.saasforge.metadatarelease.core.InstallationOwnerResolver.tenantRequirement(key));
        var qualified = io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(key, "release-portable", "1", requirements);
        var payload = io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent.encode(content);
        var digest = json.artifactDigest(key, "release-portable", "1", 1, payload, List.of(), qualified, List.of(), List.of());
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "release-portable", "1", digest), 1, payload, List.of(), qualified, List.of(), List.of());
        var model = org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.EnvironmentBindingResolver.class);
        org.mockito.Mockito.when(model.kind()).thenReturn(io.saasforge.metadatarelease.core.model.BindingValue.Kind.MODEL_PROFILE);
        org.mockito.Mockito.doAnswer(invocation -> new io.saasforge.metadatarelease.core.model.ResolvedBinding(invocation.getArgument(2), "a".repeat(64), "b".repeat(64)))
                .when(model).resolve(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var tenants = new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication, apps);
        var bindings = new java.util.LinkedHashMap<String, io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for (var requirement : artifact.environmentRequirements()) {
            var value = requirement.kind().equals("TENANT") ? new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(owner.tenantId())
                    : new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.MODEL_PROFILE,
                            new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "planner-safe", "a".repeat(64));
            var binding = requirement.kind().equals("TENANT") ? tenants.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read"), requirement, value)
                    : model.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read"), requirement, value);
            bindings.put(requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingSnapshot(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1,
                    requirement.logicalKey(), binding, json.digestValue(binding)));
        }
        var code = "skill-" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(); var roots = List.of(artifact.ref()); var artifacts = List.of(artifact);
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, code, roots, artifacts, json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, artifact.ref().originDomain()), bundle, code, "Native release protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), access.appId(), 1L, receipt.installationId(), 1,
                artifact, owner, Map.of(), bindings, Map.of(), access.actor(), access.actor(), clock.instant());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var capabilityService = org.mockito.Mockito.mock(io.saasforge.agent.application.capability.AgentCapabilityInstallationService.class);
        var skillService = org.mockito.Mockito.mock(io.saasforge.agent.application.skill.AgentSkillInstallationService.class);
        var contributorType = Class.forName("io.saasforge.app.metadatarelease.adapter.AgentReleaseMetadataContributor");
        var contributor = (io.saasforge.metadatarelease.port.MetadataContributor) contributorType.getConstructors()[0].newInstance(service, exporter, capabilityService, skillService,
                tenants, List.of(model), installationMaterials, json, clock);
        var application = (io.saasforge.metadatarelease.port.MetadataApplicationContributor) contributor;
        long count = jdbc.queryForObject("select count(*) from agent_release", Long.class);
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1);
        var ready = contributor.prepare(scope, new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(ready.validation().valid()).isTrue(); assertThat(ready.candidate()).isNull();
        assertThat(ready.requiredGates()).contains(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.READINESS);
        org.mockito.Mockito.doAnswer(invocation -> new io.saasforge.metadatarelease.core.model.ResolvedBinding(invocation.getArgument(2), "c".repeat(64), "d".repeat(64)))
                .when(model).resolve(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        assertThat(contributor.verify(scope, ready).valid()).isFalse();
        org.mockito.Mockito.doAnswer(invocation -> new io.saasforge.metadatarelease.core.model.ResolvedBinding(invocation.getArgument(2), "a".repeat(64), "b".repeat(64)))
                .when(model).resolve(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        assertThat(jdbc.queryForObject("select count(*) from agent_release", Long.class)).isEqualTo(count);
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access.actor(), clock.instant()));
        var plan = application.preview(access, receipt.installationId(), ready, Map.of()); assertThat(plan.findings()).isEmpty();
        assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
        var applied = transactions.execute(status -> application.apply(access, receipt.installationId(), plan, application.lockHead(access, plan), Map.of()));
        assertThat(applied.before()).isEqualTo(applied.after());
        assertThat(applied.nativeVersion().versionId()).isEqualTo(source.release().id());
        assertThat(service.export(original, owner, definition.code(), applied.nativeVersion().versionId()).definition()).isEqualTo(definition);
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                Map.of(artifact.ref(), plan), Map.of(), Map.of(artifact.ref(), applied.nativeVersion()), Map.of(plan.key(), applied.after()));
        assertThat(application.validateFinalState(access, view).valid()).isTrue();
        var revert = application.previewRevert(access, applied, applied.after(), Map.of(), java.util.Map.of()); assertThat(revert.findings()).isEmpty();
        transactions.execute(status -> application.revert(access, receipt.installationId(), revert, application.lockRevertHead(access, revert), Map.of()));
        assertThat(service.projection(service.inspect(original, owner, definition.code()))).isEqualTo(definition);
        assertThat(service.export(original, owner, definition.code(), applied.nativeVersion().versionId()).release().status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select count(*) from agent_release", Long.class)).isEqualTo(count);
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where installation_id=?", Long.class, receipt.installationId())).isZero();
        var other = access(owner.appId() == 1L ? 2L : 1L);
        assertThatThrownBy(() -> contributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(other, receipt.installationId(), 1), ready)).isInstanceOf(RuntimeException.class);
    }

    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort avatarAuthority;
    @Autowired io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort configuredAvatarSource;
    @ParameterizedTest @MethodSource("owners")
    void avatarSourceRequiresTheExactFrozenFileAndOwnedRoleWithCurrentAuthority(NativeMetadataOwner owner) throws Exception {
        var access = access(owner.appId()); var original = access.securityContext();
        long avatarId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var mapper = io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper();
        var body = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(content());
        ((tools.jackson.databind.node.ObjectNode) body.get("conversationExperience")).put("avatarFileId", avatarId);
        var content = mapper.treeToValue(body, AgentReleaseContent.class);
        var initial = definition(); var definition = new AgentReleaseInstallationService.Definition(initial.code(), initial.name(), initial.description(), content, List.of(), List.of());
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var published = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var source = service.export(original, owner, definition.code(), published.release().id());
        var files = org.mockito.Mockito.mock(io.saasforge.file.application.FileApplicationService.class);
        var expected = new io.saasforge.file.application.ExpectedFileBinding("AGENT_DEFINITION", source.root().id().toString(), "AVATAR");
        var fileCode = "avatar-" + avatarId;
        var command = new io.saasforge.file.application.ReadOwnedFileContentCommand(original, 1L, fileCode,
                io.saasforge.file.application.FileAccessAction.DOWNLOAD, expected, Set.of("image/png"));
        var metadata = new io.saasforge.file.application.FileAccessMetadata(fileCode, avatarId, "avatar.png", "image/png", 4L, "b".repeat(64));
        org.mockito.Mockito.when(files.describeOwnedContentSource(original, avatarId, expected))
                .thenReturn(new io.saasforge.file.application.OwnedFileContentSource(command, metadata));
        var adapterType = Class.forName("io.saasforge.app.agent.file.AgentReleaseAvatarFileSourceAdapter");
        var avatars = (io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort) adapterType.getConstructors()[0].newInstance(service, files);
        assertThat(configuredAvatarSource).isInstanceOf(io.saasforge.app.agent.file.AgentReleaseAvatarFileSourceAdapter.class);
        var actual = avatars.describe(access, source);
        assertThat(actual.ownerTenantId()).isEqualTo(1L); assertThat(actual.fileCode()).isEqualTo(fileCode);
        assertThat(actual.binding()).isEqualTo(expected); assertThat(actual.descriptor().logicalKey()).isEqualTo("agent.release.avatar");
        assertThat(actual.descriptor().purpose()).isEqualTo("AGENT_AVATAR");
        assertThat(actual.descriptor().checksumSha256()).isEqualTo(metadata.checksumSha256());
        org.mockito.Mockito.verify(files).describeOwnedContentSource(original, avatarId, expected);
        org.mockito.Mockito.clearInvocations(files);
        assertThatThrownBy(() -> avatars.describe(access(owner.appId() == 1L ? 2L : 1L), source)).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verifyNoInteractions(files);
        var wrong = new io.saasforge.file.application.FileAccessMetadata(fileCode, avatarId + 1, "avatar.png", "image/png", 4L, "b".repeat(64));
        org.mockito.Mockito.doReturn(new io.saasforge.file.application.OwnedFileContentSource(command, wrong)).when(files).describeOwnedContentSource(original, avatarId, expected);
        assertThatThrownBy(() -> avatars.describe(access, source)).isInstanceOf(RuntimeException.class);
    }
    static AgentReleaseContent content() {
        return new io.saasforge.agent.core.definition.AgentReleaseContent(
                io.saasforge.agent.core.definition.AgentExecutionMode.AGENT_LOOP, "planner-safe",
                Set.of("MULTI_MESSAGE"), "Full instruction",
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new io.saasforge.agent.core.policy.AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new io.saasforge.agent.core.policy.AgentTimingPolicy(Duration.ofMinutes(5)), Set.of("agent-runtime"), Set.of(PrincipalType.SYS_USER),
                Set.of(io.saasforge.security.AuthenticationMethod.BEARER), 4, 8, 1, 300_000L, 16_000L, 2_000L,
                65_536L, io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY, io.saasforge.agent.core.approval.AgentApprovalMode.NONE,
                java.util.Map.of("temperature", new java.math.BigDecimal("0.123456789123456789")),
                new io.saasforge.agent.core.definition.AgentConversationExperience(null, "Welcome", List.of("First question"), true));
    }
}
