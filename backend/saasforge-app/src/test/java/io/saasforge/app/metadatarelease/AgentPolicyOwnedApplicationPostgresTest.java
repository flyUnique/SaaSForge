package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ImportAutoConfiguration({io.saasforge.agent.autoconfigure.AgentPolicyInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration.class})
@org.springframework.context.annotation.Import({AgentReleaseOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class})
class AgentPolicyOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentPolicyInstallationService service;
    @Autowired AgentPolicyManagementService management;
    @Autowired io.saasforge.agent.application.definition.AgentReleaseInstallationService releaseInstallations;
    @Autowired io.saasforge.agent.application.capability.AgentCapabilityInstallationService capabilityInstallations;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.agent.port.metadata.AgentReleaseRepository releaseRows;
    @Autowired io.saasforge.agent.port.metadata.AgentDefinitionRepository definitionRows;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository capabilityRows;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort deployment;
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP,1L,null),new NativeMetadataOwner(MetadataScope.TENANT,1L,1L),
                new NativeMetadataOwner(MetadataScope.APP,2L,null),new NativeMetadataOwner(MetadataScope.TENANT,2L,1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void publishesRealNativeHistoryAndRestoresPreviousProjection(NativeMetadataOwner owner) {
        var original=context(owner.appId());var desired=definition(owner,4);var before=service.inspect(original,owner,desired);
        var projection=service.projection(before);long count=jdbc.queryForObject("select count(*) from agent_policy",Long.class);
        var prepared=service.prepare(original,owner,reference(),desired);
        assertThat(jdbc.queryForObject("select count(*) from agent_policy",Long.class)).isEqualTo(count);
        var installed=transactions.execute(status->service.publish(original,prepared,before));
        assertThat(installed.policy().policyVersion()).isEqualTo(before.history().stream().mapToInt(row->row.policyVersion()).max().orElse(0)+1);
        assertThat(installed.policy().content()).isEqualTo(desired.content());
        assertThat(installed.policy().activatedBy()).isEqualTo(original.actor().actorId());
        assertThat(service.export(original,owner,desired,installed.policy().id()).policy().id()).isEqualTo(installed.policy().id());
        assertThat(service.export(original, owner, desired.code(), installed.policy().id()).definition()).isEqualTo(desired);
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter(service, authentication, releaseRows,
                definitionRows, capabilityRows, authority, new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
        var artifactKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_POLICY", owner.scope().name(), original.appCode(), owner.tenantId() == null ? null : "admin", desired.code());
        var portable = exporter.export(access(owner.appId()), new io.saasforge.metadatarelease.core.model.ExportRequest(artifactKey, installed.policy().id(), "policy"));
        assertThat(portable.ref().version()).isEqualTo(Integer.toString(installed.policy().policyVersion()));
        assertThat(portable.payloadJson()).doesNotContain(installed.policy().id().toString());
        assertThat(io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableContent.decode(portable.payloadJson()).content()).isEqualTo(desired.content());
        assertThat(exporter.exportDependency(access(owner.appId()), portable.ref())).isEqualTo(portable);

        assertThatThrownBy(() -> service.export(original, owner, "wrong-policy", installed.policy().id())).isInstanceOf(RuntimeException.class);
        var foreign = new NativeMetadataOwner(MetadataScope.APP, owner.appId() == 1L ? 2L : 1L, null);
        assertThatThrownBy(() -> service.export(context(foreign.appId()), foreign, desired.code(), installed.policy().id())).isInstanceOf(RuntimeException.class);
        var otherOwner=new NativeMetadataOwner(owner.scope(),owner.appId()==1?2L:1L,owner.tenantId());
        assertThatThrownBy(()->service.export(context(otherOwner.appId()),otherOwner,definition(otherOwner,4),installed.policy().id()))
                .isInstanceOf(RuntimeException.class);
        var restored=transactions.execute(status->service.restore(original,prepared,installed.policy().id(),installed.after(),projection));
        assertThat(service.projection(restored)).isEqualTo(projection);
        assertThat(service.export(original,owner,desired,installed.policy().id()).policy().status()).isEqualTo(AgentPolicyStatus.RETIRED);
        if(projection==null) {
            var scope=owner.tenantId()==null?AgentPolicyScope.APP:AgentPolicyScope.TENANT;
            var ordinary=management.put(original,new AgentGovernanceQueries.PutPolicy(scope,null,content(4),0L));
            assertThat(ordinary.policyVersion()).isEqualTo(installed.policy().policyVersion()+1);
        }
        verifyPolicyProtocol(owner, portable, exporter);
    }
    @ParameterizedTest @MethodSource("owners")
    void restorationPublishesNewOrdinalAndNeverRevivesHistoricalRow(NativeMetadataOwner owner) {
        var original=context(owner.appId());var first=definition(owner,4);var before=service.inspect(original,owner,first);
        var prepared1=service.prepare(original,owner,reference(),first);
        var installed1=transactions.execute(status->service.publish(original,prepared1,before));
        var second=definition(owner,3);var prepared2=service.prepare(original,owner,reference(),second);
        var installed2=transactions.execute(status->service.publish(original,prepared2,installed1.after()));
        var prior=service.installationBeforeProjection(original,prepared2,installed2.policy().id());
        assertThat(prior).isEqualTo(first);
        var restored=transactions.execute(status->service.restore(original,prepared2,installed2.policy().id(),installed2.after(),prior));
        assertThat(service.projection(restored)).isEqualTo(first);
        assertThat(restored.active().policyVersion()).isEqualTo(installed2.policy().policyVersion()+1);
        assertThat(restored.active().id()).isNotEqualTo(installed1.policy().id());
        assertThat(service.export(original,owner,first,installed1.policy().id()).policy().status()).isEqualTo(AgentPolicyStatus.RETIRED);
        assertThatThrownBy(()->transactions.execute(status->service.restore(original,prepared2,installed2.policy().id(),restored,prior)))
                .isInstanceOf(RuntimeException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void databaseRejectsPublishedContentMutationAndDeletion(NativeMetadataOwner owner) {
        var original=context(owner.appId());var definition=definition(owner,4);var before=service.inspect(original,owner,definition);
        var prepared=service.prepare(original,owner,reference(),definition);
        var installed=transactions.execute(status->service.publish(original,prepared,before));
        assertThatThrownBy(()->jdbc.update("update agent_policy set max_model_turns=2 where id=?",installed.policy().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("delete from agent_policy where id=?",installed.policy().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(service.inspect(original,owner,definition)).isEqualTo(installed.after());
    }
    @ParameterizedTest @MethodSource("owners")
    void ordinaryManagementCanReplaceNativePublicationAndInvalidatesItsPreparedRestore(NativeMetadataOwner owner) {
        var original=context(owner.appId());var definition=definition(owner,4);var before=service.inspect(original,owner,definition);
        var prepared=service.prepare(original,owner,reference(),definition);
        var installed=transactions.execute(status->service.publish(original,prepared,before));
        var scope=owner.tenantId()==null?AgentPolicyScope.APP:AgentPolicyScope.TENANT;
        var ordinary=management.put(original,new AgentGovernanceQueries.PutPolicy(scope,null,content(3),installed.policy().versionNo()));
        assertThat(ordinary.policyVersion()).isEqualTo(installed.policy().policyVersion()+1);
        var current=service.inspect(original,owner,definition);
        assertThatThrownBy(()->transactions.execute(status->service.restore(original,prepared,installed.policy().id(),current,
                service.installationBeforeProjection(original,prepared,installed.policy().id())))).isInstanceOf(RuntimeException.class);
        assertThat(service.inspect(original,owner,definition)).isEqualTo(current);
    }
    @ParameterizedTest @MethodSource("owners")
    void freshRelaxationPermissionRevocationRejectsRestoreWithoutNativeWrites(NativeMetadataOwner owner) {
        var original=context(owner.appId());var definition=definition(owner,4);var first=service.prepare(original,owner,reference(),definition);
        var installed1=transactions.execute(status->service.publish(original,first,service.inspect(original,owner,definition)));
        var second=service.prepare(original,owner,reference(),definition(owner,3));
        var installed2=transactions.execute(status->service.publish(original,second,installed1.after()));
        var projection=service.installationBeforeProjection(original,second,installed2.policy().id());
        transactions.executeWithoutResult(status->{
            jdbc.update("update sys_permission set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='fixture:AgentPolicyOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where status<>'DISABLED' and permission_code='agent:policy:relax'");
            assertThatThrownBy(()->service.restore(original,second,installed2.policy().id(),installed2.after(),projection)).isInstanceOf(RuntimeException.class);
            assertThat(service.inspect(original,owner,definition)).isEqualTo(installed2.after());
            status.setRollbackOnly();
        });
    }
    @ParameterizedTest @MethodSource("owners")
    void ordinaryManagementCannotBypassTheCurrentRelaxationGrant(NativeMetadataOwner owner) {
        var original=context(owner.appId());var definition=definition(owner,4);var before=service.inspect(original,owner,definition);
        var prepared=service.prepare(original,owner,reference(),definition);
        var installed=transactions.execute(status->service.publish(original,prepared,before));
        transactions.executeWithoutResult(status->{
            jdbc.update("update sys_permission set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='fixture:AgentPolicyOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where status<>'DISABLED' and permission_code='agent:policy:relax'");
            var scope=owner.tenantId()==null?AgentPolicyScope.APP:AgentPolicyScope.TENANT;
            assertThatThrownBy(()->management.put(original,new AgentGovernanceQueries.PutPolicy(scope,null,content(5),installed.policy().versionNo())))
                    .isInstanceOf(RuntimeException.class);
            assertThat(service.inspect(original,owner,definition)).isEqualTo(installed.after());
            status.setRollbackOnly();
        });
    }
    @org.junit.jupiter.api.Test
    void nativeInstallationAndOrdinaryManagementSerializeOnTheSamePolicySlot() throws Exception {
        var owner=new NativeMetadataOwner(MetadataScope.APP,1L,null);var original=context(1);var definition=definition(owner,4);
        var before=service.inspect(original,owner,definition);var prepared=service.prepare(original,owner,reference(),definition);
        var installed=transactions.execute(status->service.publish(original,prepared,before));
        var replacement=service.prepare(original,owner,reference(),definition(owner,3));
        var held=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var entered=new java.util.concurrent.CountDownLatch(1);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var holder=executor.submit(()->transactions.execute(status->{
                service.lock(original,replacement);held.countDown();
                try { if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("lock test timeout"); }
                catch(InterruptedException exception) { Thread.currentThread().interrupt();throw new IllegalStateException(exception); }
                return null;
            }));
            assertThat(held.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var ordinary=executor.submit(()->{
                entered.countDown();return management.put(original,new AgentGovernanceQueries.PutPolicy(AgentPolicyScope.APP,null,content(3),installed.policy().versionNo()));
            });
            assertThat(entered.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            try {
                assertThatThrownBy(()->ordinary.get(250,java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
            } finally { release.countDown(); }
            holder.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(ordinary.get(10,java.util.concurrent.TimeUnit.SECONDS).policyVersion()).isEqualTo(installed.policy().policyVersion()+1);
        } finally { release.countDown(); }
    }
    @ParameterizedTest @MethodSource("owners")
    void pinnedPolicyExportUsesLogicalTargetIdentityAndExactNativeVersions(NativeMetadataOwner owner) {
        var original = context(owner.appId());
        var capDefinition = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var capPrepared = capabilityInstallations.prepare(original, owner, reference(), capDefinition, access(original.appId()).requireExecutionFence());
        var cap = transactions.execute(status -> capabilityInstallations.publish(original, capPrepared, capabilityInstallations.inspect(original, owner, capDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var releaseDefinition = AgentReleaseOwnedApplicationPostgresTest.definition();
        var releasePrepared = releaseInstallations.prepare(original, owner, reference(), releaseDefinition, access(original.appId()).requireExecutionFence());
        var release = transactions.execute(status -> releaseInstallations.publish(original, releasePrepared, releaseInstallations.inspect(original, owner, releaseDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter(service, authentication, releaseRows, definitionRows, capabilityRows, authority, json);
        for (var target : java.util.List.of(AgentPolicyTarget.forCapability(cap.version().id()), AgentPolicyTarget.forAgentRelease(release.release().id()))) {
            var desired = new AgentPolicyInstallationService.Definition(AgentPolicyCodes.RUNTIME, target, content(4));
            var prepared = service.prepare(original, owner, reference(), desired);
            var policy = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, desired)));
            String code = target.scope() == AgentPolicyScope.CAPABILITY ? capDefinition.code() : releaseDefinition.code();
            String logical = AgentPolicyCodes.RUNTIME + ":" + target.scope() + ":" + owner.scope() + ":" + code + ":1";
            var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_POLICY", owner.scope().name(), original.appCode(), owner.tenantId() == null ? null : "admin", logical);
            var artifact = exporter.export(access(owner.appId()), new io.saasforge.metadatarelease.core.model.ExportRequest(key, policy.policy().id(), "policy-pinned"));
            assertThat(artifact.payloadJson()).doesNotContain(target.scopeRefId().toString(), policy.policy().id().toString());
            String targetKey = io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(artifact.ref(), "agent.policy.target");
            assertThat(artifact.environmentRequirements()).anyMatch(requirement -> requirement.logicalKey().equals(targetKey));
            assertThat(exporter.exportDependency(access(owner.appId()), artifact.ref())).isEqualTo(artifact);
            var requirement = artifact.environmentRequirements().stream().filter(value -> value.logicalKey().equals(targetKey)).findFirst().orElseThrow();
            var resolver = target.scope() == AgentPolicyScope.CAPABILITY
                    ? io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver.capability(capabilityRows, deployment, authority)
                    : io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver.release(definitionRows, releaseRows, authority);
            var value = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(resolver.kind(), owner, code, "1");
            var bindingScope = new io.saasforge.metadatarelease.core.model.BindingScope(access(owner.appId()), owner, "metadata-release:binding:read");
            assertThat(resolver.resolve(bindingScope, requirement, value).value()).isEqualTo(value);
            assertThat(resolver.resolveVersionId(bindingScope, requirement, value)).isEqualTo(target.scopeRefId());
            var candidates = resolver.candidates(bindingScope, requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, code));
            assertThat(candidates.items()).anyMatch(item -> item.value().equals(value));
            verifyPolicyProtocol(owner, artifact, exporter);
            var foreignValue = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(resolver.kind(),
                    new NativeMetadataOwner(owner.scope(), owner.appId() == 1L ? 2L : 1L, owner.tenantId()), code, "1");
            assertThatThrownBy(() -> resolver.resolve(bindingScope, requirement, foreignValue)).isInstanceOf(RuntimeException.class);

            var wrongKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_POLICY", owner.scope().name(), original.appCode(), key.tenantCode(), AgentPolicyCodes.RUNTIME);
            assertThatThrownBy(() -> exporter.export(access(owner.appId()), new io.saasforge.metadatarelease.core.model.ExportRequest(wrongKey, policy.policy().id(), "policy-pinned"))).isInstanceOf(RuntimeException.class);
        }
    }
    private void verifyPolicyProtocol(NativeMetadataOwner owner, io.saasforge.metadatarelease.core.model.PortableArtifact artifact,
            io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter exporter) {
        var access = access(owner.appId()); var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var releaseResolver = io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver.release(definitionRows, releaseRows, authority);
        var capabilityResolver = io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver.capability(capabilityRows, deployment, authority);
        var tenants = new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication, apps);
        var bindings = new java.util.LinkedHashMap<String, io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for (var requirement : artifact.environmentRequirements()) {
            io.saasforge.metadatarelease.core.model.ResolvedBinding resolved;
            if (requirement.kind().equals("TENANT")) {
                resolved = tenants.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, owner.appId(), null), "metadata-release:binding:read"), requirement,
                        new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(owner.tenantId()));
            } else {
                var resolver = requirement.kind().equals("AGENT_RELEASE") ? releaseResolver : capabilityResolver;
                var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read");
                var candidate = resolver.candidates(scope, requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, "")).items().getFirst();
                resolved = resolver.resolve(scope, requirement, candidate.value());
            }
            bindings.put(requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingSnapshot(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, requirement.logicalKey(), resolved, json.digestValue(resolved)));
        }
        var roots = java.util.List.of(artifact.ref()); var artifacts = java.util.List.of(artifact); var code = "policy-" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, code, roots, artifacts, json.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, artifact.ref().originDomain()), bundle, code, "Native policy protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), access.appId(), 1L, receipt.installationId(), 1,
                artifact, owner, java.util.Map.of(), bindings, java.util.Map.of(), access.actor(), access.actor(), java.time.Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor = new io.saasforge.app.metadatarelease.adapter.AgentPolicyMetadataContributor(service, exporter, releaseResolver, capabilityResolver, tenants, installationMaterials, json, java.time.Clock.systemUTC());
        var ready = contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1), new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(ready.validation().valid()).isTrue(); assertThat(ready.candidate()).isNull();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access.actor(), java.time.Instant.now()));
        var plan = contributor.preview(access, receipt.installationId(), ready, java.util.Map.of()); assertThat(plan.findings()).isEmpty();
        var unrelatedSource = new io.saasforge.metadatarelease.core.model.ArtifactRef(
                new io.saasforge.metadatarelease.core.model.ArtifactKey("CACHE_POLICY", "APP", access.appCode(), null, "other-resource"),
                "other-domain", "1", "a".repeat(64));
        var unrelatedVersion = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(unrelatedSource,
                new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey("CACHE_POLICY", new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), "other-resource"),
                901L, 902L, new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest("b".repeat(64)), "c".repeat(64), "d".repeat(64), "e".repeat(64));
        // The coordinator supplies every preceding item, including independent resources in a mixed bundle.
        var applied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), plan, contributor.lockHead(access, plan),
                java.util.Map.of(unrelatedSource, unrelatedVersion)));
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                java.util.Map.of(artifact.ref(), plan), java.util.Map.of(), java.util.Map.of(artifact.ref(), applied.nativeVersion()), java.util.Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(access, view).valid()).isTrue();
        var revert = contributor.previewRevert(access, applied, applied.after(), java.util.Map.of(), java.util.Map.of()); assertThat(revert.findings()).isEmpty();
        var reverted = transactions.execute(status -> contributor.revert(access, receipt.installationId(), revert, contributor.lockRevertHead(access, revert), java.util.Map.of(unrelatedSource, unrelatedVersion)));
        var revertedView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,
                java.util.Map.of(), java.util.Map.of(artifact.ref(), revert), java.util.Map.of(artifact.ref(), reverted.nativeVersion()), java.util.Map.of(plan.key(), reverted.after()));
        assertThat(contributor.validateFinalState(access, revertedView).valid()).isTrue();
    }
    private static AgentPolicyInstallationService.Definition definition(NativeMetadataOwner owner,int turns) {
        return new AgentPolicyInstallationService.Definition(AgentPolicyCodes.RUNTIME,
                owner.tenantId()==null?AgentPolicyTarget.forApp():AgentPolicyTarget.forTenant(),content(turns));
    }
    private static AgentPolicyContent content(int turns) {
        return new AgentPolicyContent(false,turns,8,2,300_000L,64_000L,8_000L,524_288L,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,AgentApprovalMode.DUAL);
    }
    private static NativeInstallationReference reference() {
        return new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1,"a".repeat(64));
    }
}
