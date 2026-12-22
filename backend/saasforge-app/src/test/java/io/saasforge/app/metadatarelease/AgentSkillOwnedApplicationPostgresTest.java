package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillReleaseMapper;
import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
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

@ImportAutoConfiguration({io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration.class})
@Import({AgentSkillOwnedApplicationPostgresTest.ResourceFixture.class, AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class})
class AgentSkillOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentSkillEntityConverter converter;
    @Autowired AgentSkillReleaseMapper releaseMapper;
    @Autowired AgentSkillInstallationService service;
    @Autowired AgentSkillService skills;
    @Autowired io.saasforge.agent.port.metadata.AgentSkillReleaseRepository releases;
    @Autowired io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository definitions;
    @Autowired io.saasforge.agent.application.capability.AgentCapabilityInstallationService capabilityService;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository capabilityRows;
    @Autowired io.saasforge.agent.port.metadata.AgentMcpConnectionRepository mcpConnections;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.iam.application.IamPermissionBindingCatalog permissions;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority;
    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void nativePublicationExactSourceAndNoneRestorePreserveRealHistory(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var before = service.inspect(original, owner, definition.code());
        long count = jdbc.queryForObject("select count(*) from agent_skill_release", Long.class);
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        assertThat(jdbc.queryForObject("select count(*) from agent_skill_release", Long.class)).isEqualTo(count);
        var resumed = transactions.execute(status -> service.resume(original, owner, prepared.reference(), definition, prepared.resources()));
        assertThat(resumed).isEqualTo(prepared);
        var installed = transactions.execute(status -> service.publish(original, resumed, before, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(installed.release().content()).isEqualTo(definition.content());
        assertThat(installed.release().publishedById()).isEqualTo(original.actor().actorId());
        assertThat(installed.release().scope().tenantId()).isEqualTo(owner.tenantId());
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().id()).isEqualTo(installed.release().id());
        assertThat(service.exportVersion(original, owner, definition.code(), 1).release().id()).isEqualTo(installed.release().id());
        assertThatThrownBy(() -> service.export(original, owner, definition.code(), 1L)).isInstanceOf(RuntimeException.class);
        long foreignApp = owner.appId() == 1L ? 2L : 1L;
        assertThatThrownBy(() -> service.export(context(foreignApp), new NativeMetadataOwner(owner.scope(), foreignApp, owner.tenantId()),
                definition.code(), installed.release().id())).isInstanceOf(RuntimeException.class);
        var exporter = sourceExporter(); var sourceAccess = access(owner.appId());
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_SKILL_RELEASE", owner.scope().name(), sourceAccess.appCode(), owner.tenantId() == null ? null : "admin", definition.code());
        var artifact = exporter.export(sourceAccess, new io.saasforge.metadatarelease.core.model.ExportRequest(key, installed.release().id(), "skill-source"));
        assertThat(artifact.ref().version()).isEqualTo("1");
        assertThat(artifact.payloadJson()).doesNotContain(installed.release().id().toString());
        assertThat(exporter.exportDependency(sourceAccess, artifact.ref())).isEqualTo(artifact);
        assertThatThrownBy(() -> exporter.export(sourceAccess, new io.saasforge.metadatarelease.core.model.ExportRequest(key, 1L, "skill-source"))).isInstanceOf(RuntimeException.class);
        var restoration = service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.release().id(), installed.after(), restoration));
        assertThat(service.projection(restored)).isNull();
        assertThat(exporter.exportDependency(sourceAccess, artifact.ref())).isEqualTo(artifact);
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().status()).isEqualTo(AgentSkillReleaseStatus.RETIRED);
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
        var desired = new AgentSkillInstallationService.Definition(definition.code(), "Changed name", "Changed description", definition.content(), List.of(), List.of());
        var second = service.prepare(original, owner, reference(), desired, access(original.appId()).requireExecutionFence());
        var installed2 = transactions.execute(status -> service.publish(original, second, installed1.after(), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(releases.hasOtherBlockingReferences(installed1.release().scope(), installed1.release().id())).isTrue();
        var prior = service.installationBeforeProjection(original, second, installed2.release().id());
        var restoration = service.prepareRestoration(original, second, installed2.release().id(), installed2.after(), prior, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, second, installed2.release().id(), installed2.after(), restoration));
        assertThat(service.projection(restored)).isEqualTo(definition);
        assertThat(service.exportVersion(original, owner, definition.code(), 3).release().id()).isNotEqualTo(installed1.release().id());
        assertThat(service.export(original, owner, definition.code(), installed2.release().id()).release().status()).isEqualTo(AgentSkillReleaseStatus.RETIRED);
        assertThat(restored.history().maxOrdinal()).isEqualTo(3);
        assertThat(releases.hasOtherBlockingReferences(installed1.release().scope(), installed1.release().id())).isFalse();
    }
    @ParameterizedTest @MethodSource("owners")
    void publishedNativeContentCannotBeChangedOrDeleted(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition(); var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThatThrownBy(() -> jdbc.update("update agent_skill_release set content_hash=? where id=?", "f".repeat(64), installed.release().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from agent_skill_release where id=?", installed.release().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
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
        var author = io.saasforge.agent.core.skill.AgentSkillDefinition.create(id, scope, definition.code(), "Author name", "Author description", PrincipalType.SYS_USER, original.actor().actorId(), java.time.Instant.EPOCH);
        transactions.execute(status -> { definitions.insert(author); return null; });
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, prepared, installed.release().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.release().id(), installed.after(), plan));
        assertThat(restored.root().name()).isEqualTo("Author name");
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), definition.code()).orElseThrow().id()).isEqualTo(author.id());
        var actionId = jdbc.queryForObject("select id from metadata_native_installation_action where resource_type=? and native_version_id=? and action='RESTORE'", Long.class,
                "AGENT_SKILL_RELEASE", installed.release().id());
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
        jdbc.update("update agent_skill_definition set status='DISABLED',updated_by_type='SYS_USER',updated_by_id=?,updated_at=now(),version_no=version_no+1 where id=?",
                original.actor().actorId(), installed.after().root().id());
        assertThat(service.export(original, owner, definition.code(), installed.release().id()).release().id()).isEqualTo(installed.release().id());
        assertThatThrownBy(() -> service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.prepareRestoration(original, prepared, installed.release().id(),
                service.inspect(original, owner, definition.code()), null, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void activeSkillDependencyPreventsAutomaticRestorationUntilItIsWithdrawn(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var firstDefinition = definition();
        var firstPrepared = service.prepare(original, owner, reference(), firstDefinition, access(original.appId()).requireExecutionFence());
        var first = transactions.execute(status -> service.publish(original, firstPrepared, service.inspect(original, owner, firstDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var nextDefinition = definition();
        var dependent = new AgentSkillInstallationService.Definition(nextDefinition.code(), nextDefinition.name(), nextDefinition.description(), nextDefinition.content(),
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(first.release().id(),
                        new io.saasforge.agent.core.skill.AgentSkillRef(firstDefinition.code(), 1))), List.of());
        var secondPrepared = service.prepare(original, owner, reference(), dependent, access(original.appId()).requireExecutionFence());
        var second = transactions.execute(status -> service.publish(original, secondPrepared, service.inspect(original, owner, dependent.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThatThrownBy(() -> service.prepareRestoration(original, firstPrepared, first.release().id(), first.after(), null, access(original.appId()).requireExecutionFence()))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("REFERENCED");
        var secondPlan = service.prepareRestoration(original, secondPrepared, second.release().id(), second.after(), null, access(original.appId()).requireExecutionFence());
        transactions.execute(status -> service.restore(original, secondPrepared, second.release().id(), second.after(), secondPlan));
        var firstPlan = service.prepareRestoration(original, firstPrepared, first.release().id(), first.after(), null, access(original.appId()).requireExecutionFence());
        assertThat(transactions.execute(status -> service.restore(original, firstPrepared, first.release().id(), first.after(), firstPlan)).selected()).isNull();
    }
    @ParameterizedTest @MethodSource("owners")
    void restorationChecksTheWholeChainAfterSecurityRetirementAndAllowsWithdrawalOnceItIsClear(NativeMetadataOwner owner) {
        var original = context(owner.appId());
        var root = installSkill(owner, null);
        var plan = service.prepareRestoration(original, root.prepared(), root.release().id(), root.after(), null,
                access(owner.appId()).requireExecutionFence());
        var second = installSkill(owner, root);
        var third = installSkill(owner, second);
        var last = installSkill(owner, third);
        revokeSkill(owner, second);
        revokeSkill(owner, third);
        assertThat(releases.activeVersionReferences(root.release().scope(), root.release().id())).isEmpty();
        assertThatThrownBy(() -> service.validatePlannedRestoration(original, root.prepared(),
                root.release().id(), root.after(), null, List.of()))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, root.prepared(),
                root.release().id(), root.after(), plan))).hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        assertThat(service.inspect(original, owner, root.prepared().definition().code())).isEqualTo(root.after());

        revokeSkill(owner, last);
        var restored = transactions.execute(status -> service.restore(original, root.prepared(),
                root.release().id(), root.after(), plan));
        assertThat(restored.selected()).isNull();
        assertThat(service.export(original, owner, root.prepared().definition().code(), root.release().id())
                .release().status()).isEqualTo(AgentSkillReleaseStatus.RETIRED);
    }

    private AgentSkillInstallationService.Applied installSkill(
            NativeMetadataOwner owner, AgentSkillInstallationService.Applied dependency) {
        var original = context(owner.appId());
        var base = definition();
        var definition = dependency == null ? base : new AgentSkillInstallationService.Definition(
                base.code(), base.name(), base.description(), base.content(),
                List.of(new AgentSkillDependency(dependency.release().id(),
                        new AgentSkillRef(dependency.prepared().definition().code(), dependency.release().releaseNo()))),
                List.of());
        var prepared = service.prepare(original, owner, reference(), definition, access(owner.appId()).requireExecutionFence());
        return transactions.execute(status -> service.publish(original, prepared,
                service.inspect(original, owner, definition.code()), AgentPublicationDisposition.CURRENT));
    }

    private void revokeSkill(NativeMetadataOwner owner, AgentSkillInstallationService.Applied item) {
        var version = item.release();
        skills.securityRetire(context(owner.appId()), new AgentSkillCommands.ReleaseAction(owner.scope(),
                version.definitionId(), version.id(), version.versionNo(), "Dependent revoked", "revoke-" + version.id()));
    }

    @ParameterizedTest @MethodSource("owners")
    void stagedPublicationCannotActivateAfterDependencySecurityRevocation(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var firstDefinition = definition();
        var prepared = service.prepare(original, owner, reference(), firstDefinition, access(original.appId()).requireExecutionFence());
        var first = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, firstDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var scope = first.release().scope();
        var root = io.saasforge.agent.core.skill.AgentSkillDefinition.create(
                io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), scope, definition().code(), "Dependent", null,
                PrincipalType.SYS_USER, original.actor().actorId(), java.time.Instant.EPOCH);
        definitions.insert(root);
        var staged = io.saasforge.agent.core.skill.AgentSkillRelease.stage(
                io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), scope, root.id(), 1, content(),
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(first.release().id(),
                        new io.saasforge.agent.core.skill.AgentSkillRef(firstDefinition.code(), 1))), List.of(),
                "dependency-race-" + root.id(), "a".repeat(64), PrincipalType.SYS_USER, original.actor().actorId(), java.time.Instant.EPOCH);
        transactions.executeWithoutResult(status -> releases.insert(staged));
        var retired = first.release().retire(PrincipalType.SYS_USER, original.actor().actorId(), java.time.Instant.now());
        boolean retiredApplied = Boolean.TRUE.equals(transactions.execute(status -> releases.updateStatusIfVersionMatches(retired, first.release().versionNo())));
        assertThat(retiredApplied).isTrue();
        var activated = staged.activate(PrincipalType.SYS_USER, original.actor().actorId(), retired.retiredAt());
        assertThatThrownBy(() -> transactions.execute(status ->
                releases.updateStatusIfVersionMatches(activated, staged.versionNo())))
                .isInstanceOfSatisfying(ApplicationException.class, failure -> {
                    assertThat(failure.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(failure.errorCode()).isEqualTo("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
                });
        // Verify the database guard independently of the repository's earlier graph check.
        assertThatThrownBy(() -> transactions.execute(status -> releaseMapper.updateStatusIfVersionMatches(
                converter.toReleaseEntity(activated), staged.versionNo())))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("dependency");
        assertThat(releases.findExactHistory(scope, root.id(), staged.id()).orElseThrow().status()).isEqualTo(AgentSkillReleaseStatus.STAGED);
    }
    private io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter sourceExporter() {
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var capabilities = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(capabilityService, authentication,
                capabilityRows, permissions, mcpConnections, json);
        return new io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter(service, releases, capabilityRows, capabilities,
                authentication, permissions, mcpConnections, authority, json);
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void sourceClosurePinsActualSkillAndCapabilityArtifactsWithoutNativeIds(long appId) {
        var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null); var original = context(appId);
        var capDefinition = AgentCapabilityOwnedApplicationPostgresTest.definition(); var capPrepared = capabilityService.prepare(original, owner, reference(), capDefinition, access(original.appId()).requireExecutionFence());
        var cap = transactions.execute(status -> capabilityService.publish(original, capPrepared, capabilityService.inspect(original, owner, capDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var childDefinition = definition(); var childPrepared = service.prepare(original, owner, reference(), childDefinition, access(original.appId()).requireExecutionFence());
        var child = transactions.execute(status -> service.publish(original, childPrepared, service.inspect(original, owner, childDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var base = definition();
        var parentDefinition = new AgentSkillInstallationService.Definition(base.code(), base.name(), base.description(), base.content(),
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(child.release().id(), new io.saasforge.agent.core.skill.AgentSkillRef(childDefinition.code(), 1))),
                List.of(new io.saasforge.agent.core.skill.AgentSkillCapabilityDependency(cap.version().id(), cap.version().ref())));
        var parentPrepared = service.prepare(original, owner, reference(), parentDefinition, access(original.appId()).requireExecutionFence());
        var parent = transactions.execute(status -> service.publish(original, parentPrepared, service.inspect(original, owner, parentDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_SKILL_RELEASE", "APP", original.appCode(), null, parentDefinition.code());
        var exporter = sourceExporter(); var artifact = exporter.export(access(appId), new io.saasforge.metadatarelease.core.model.ExportRequest(key, parent.release().id(), "closure-source"));
        assertThat(artifact.dependencies()).extracting(ref -> ref.key().resourceType()).containsExactlyInAnyOrder("AGENT_SKILL_RELEASE", "AGENT_CAPABILITY");
        assertThat(artifact.payloadJson()).doesNotContain(child.release().id().toString(), cap.version().id().toString());
        assertThat(exporter.exportDependency(access(appId), artifact.ref())).isEqualTo(artifact);
    }
    private static AgentSkillInstallationService.Definition definition() {
        return new AgentSkillInstallationService.Definition("portable_" + java.util.UUID.randomUUID().toString().replace("-", ""), "Portable Agent", "description", content(), List.of(), List.of());
    }
    private static NativeInstallationReference reference() {
        return new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, "a".repeat(64));
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class ResourceFixture {
        @Bean io.saasforge.agent.port.runtime.CapabilityExecutor controlledSkillDependencyExecutor() {
            return new io.saasforge.agent.application.runtime.LocalTrustedCapabilityExecutor(List.of(
                    new io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler() {
                        public boolean supportsDefinition(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration) {
                            return declaration.code().startsWith("portable_")
                                    && declaration.kind() == io.saasforge.agent.core.capability.AgentCapabilityKind.TOOL
                                    && declaration.specification().executionTarget() == io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.LOCAL_TRUSTED;
                        }
                        public String deploymentRevision(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration) {
                            if (!supportsDefinition(declaration)) throw new IllegalArgumentException("Unsupported controlled fixture");
                            return AgentSkillInstallationService.digest(Map.of("fixture", "skill-native-dependency", "behaviorRevision", 1));
                        }
                        public boolean supports(io.saasforge.agent.core.capability.AgentCapabilityVersion version) {
                            return supportsDefinition(new io.saasforge.agent.core.capability.AgentCapabilityDeclaration(version.ref().capabilityCode(), "Controlled fixture", version.kind(),
                                    io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(version)));
                        }
                        public io.saasforge.agent.port.runtime.CapabilityDispatchResult execute(io.saasforge.agent.port.runtime.CapabilityExecutionCommand command) {
                            return io.saasforge.agent.port.runtime.CapabilityResults.rejected(command.toolCallId(), "FIXTURE_EXECUTION_NOT_REQUESTED");
                        }
                    }));
        }
        @Bean io.saasforge.agent.port.metadata.AgentSkillResourcePort controlledSkillResources() {
            return new io.saasforge.agent.port.metadata.AgentSkillResourcePort() {
                public Evidence inspect(io.saasforge.security.SecurityContext original, NativeMetadataOwner owner,
                        io.saasforge.agent.core.skill.AgentSkillContent content, io.saasforge.metadata.installation.NativeExecutionFence fence) {
                    if (!content.resourceRefs().isEmpty()) throw new IllegalArgumentException("Native database fixture has no MCP discovery");
                    return new Evidence(io.saasforge.agent.application.skill.AgentSkillInstallationService.digest(content));
                }
                public Evidence lock(io.saasforge.security.SecurityContext original, NativeMetadataOwner owner,
                        io.saasforge.agent.core.skill.AgentSkillContent content) { return new Evidence(io.saasforge.agent.application.skill.AgentSkillInstallationService.digest(content)); }
            };
        }
    }
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired java.time.Clock clock;
    @Autowired io.saasforge.app.metadatarelease.adapter.AgentSkillMetadataContributor configuredContributor;
    @Autowired io.saasforge.metadatarelease.core.ReleaseBundleService configuredBundles;
    @ParameterizedTest @MethodSource("owners")
    void portableSkillReusesItsExactCurrentBodyWithoutPublicationOrWithdrawal(NativeMetadataOwner owner) throws Exception {
        var access = access(owner.appId()); var original = access.securityContext(); var definition = definition();
        var firstReady = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var source = transactions.execute(status -> service.publish(original, firstReady, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var capabilityExporter = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(capabilityService, authentication, capabilityRows, permissions, mcpConnections, json);
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter(service, releases, capabilityRows, capabilityExporter,
                authentication, permissions, mcpConnections, authority, json);
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_SKILL_RELEASE", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", definition.code());
        var artifact = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, source.release().id(), "skill-portable"));
        var tenants = new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication, apps);
        var bindings = new java.util.LinkedHashMap<String, io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for (var requirement : artifact.environmentRequirements()) {
            var binding = tenants.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read"),
                    requirement, new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(owner.tenantId()));
            bindings.put(requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingSnapshot(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1,
                    requirement.logicalKey(), binding, json.digestValue(binding)));
        }
        var code = "skill-" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(); var roots = List.of(artifact.ref()); var artifacts = List.of(artifact);
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, code, roots, artifacts, json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, artifact.ref().originDomain()), bundle, code, "Native skill protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), access.appId(), 1L, receipt.installationId(), 1,
                artifact, owner, Map.of(), bindings, Map.of(), access.actor(), access.actor(), clock.instant());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor = new io.saasforge.app.metadatarelease.adapter.AgentSkillMetadataContributor(service, exporter, capabilityService, mcpConnections,
                tenants, List.of(), installationMaterials, json, clock);
        var application = (io.saasforge.metadatarelease.port.MetadataApplicationContributor) contributor;
        assertThat(configuredContributor.descriptor().resourceType()).isEqualTo("AGENT_SKILL_RELEASE");
        assertThat(configuredBundles.resourceTypes()).extracting(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor::resourceType).contains("AGENT_SKILL_RELEASE");
        long count = jdbc.queryForObject("select count(*) from agent_skill_release", Long.class);
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1);
        var ready = contributor.prepare(scope, new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(ready.validation().valid()).isTrue(); assertThat(ready.candidate()).isNull();
        assertThat(ready.requiredGates()).contains(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.READINESS);
        assertThat(jdbc.queryForObject("select count(*) from agent_skill_release", Long.class)).isEqualTo(count);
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
        assertThat(service.export(original, owner, definition.code(), applied.nativeVersion().versionId()).release().status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select count(*) from agent_skill_release", Long.class)).isEqualTo(count);
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where installation_id=?", Long.class, receipt.installationId())).isZero();
        var other = access(owner.appId() == 1L ? 2L : 1L);
        assertThatThrownBy(() -> contributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(other, receipt.installationId(), 1), ready)).isInstanceOf(RuntimeException.class);
    }

    static io.saasforge.agent.core.skill.AgentSkillContent content() {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        return new io.saasforge.agent.core.skill.AgentSkillContent("Full native skill body", mapper.createArrayNode(), mapper.createObjectNode());
    }
}
