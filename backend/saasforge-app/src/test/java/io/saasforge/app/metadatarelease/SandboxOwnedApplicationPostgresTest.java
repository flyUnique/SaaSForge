package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Type;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import java.time.Clock;
import io.saasforge.app.metadatarelease.adapter.SandboxMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.SandboxPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.SandboxPortableContent;
import io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ImportAutoConfiguration(io.saasforge.sandbox.autoconfigure.SandboxConfigurationInstallationAutoConfiguration.class)
@Import(SandboxOwnedApplicationPostgresTest.Configuration.class)
class SandboxOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    static final String TEMPLATE="{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}";
    @MockitoBean SandboxProviderRegistry providers;
    @Autowired SandboxConfigurationInstallationService service;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired SandboxConfigurationRepository repository;
    @Autowired ReleasePromotionRepository receptions;
    @Autowired SandboxConfigurationService configurations;
    @TestConfiguration(proxyBeanMethods=false)
    static class Configuration {
        @Bean SandboxConfigurationService nativeConfigurations(SandboxConfigurationRepository repository,Clock clock,SandboxProviderRegistry providers,org.springframework.transaction.PlatformTransactionManager transactions) {
            return new SandboxConfigurationService(repository,com.baomidou.mybatisplus.core.toolkit.IdWorker::getId,clock,providers,
                    new org.springframework.transaction.support.TransactionTemplate(transactions));
        }
    }
    record Fixture(NativeMetadataOwner owner,Type type) { }
    static Stream<Fixture> fixtures() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP,1L,null),new NativeMetadataOwner(MetadataScope.APP,2L,null),new NativeMetadataOwner(MetadataScope.GLOBAL,null,null))
                .flatMap(owner->Stream.of(Type.values()).map(type->new Fixture(owner,type)));
    }
    @BeforeEach void registerStaticProviderDeclaration() {
        var binding=mock(io.saasforge.sandbox.provider.SandboxProviderBinding.class);
        var provider=mock(io.saasforge.sandbox.provider.SandboxProvider.class);
        when(binding.provider()).thenReturn(provider);when(binding.providerCode()).thenReturn("fixture-provider");when(binding.protocolVersion()).thenReturn("v1");
        when(provider.providerCode()).thenReturn("fixture-provider");
        when(provider.testConnection(any(), any())).thenAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new io.saasforge.sandbox.provider.SandboxProviderHealth(true, "Controlled provider fixture healthy");
        });
        when(provider.conformanceDeclaration()).thenReturn(io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration.completeBaseline());when(provider.allowedRouteScopes()).thenReturn(Set.of(MetadataScope.APP,MetadataScope.GLOBAL));
        when(providers.require("fixture-provider","v1")).thenReturn(binding);when(providers.listRegistered()).thenReturn(List.of(binding));
    }
    @ParameterizedTest @MethodSource("fixtures")
    void realFixedVersionPublicationAndQualifiedNoneRestorationRetainNativeHistory(Fixture fixture) {
        var owner=fixture.owner();var original=context(owner.appId()==null?1L:owner.appId());
        var code="sandbox_owned_"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var content=content(original,owner,fixture.type(),code);var before=service.inspect(original,owner,content);
        assertThat(before.id()).isNull();var reference=new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1,"a".repeat(64));
        var prepared=service.prepare(original,owner,reference,content);
        assertThat(service.inspect(original,owner,content)).isEqualTo(before);
        var applied=transactions.execute(status->service.publish(original,prepared,before));
        assertThat(applied.after().id()).isPositive();assertThat(applied.after().content()).isEqualTo(content);
        assertThat(service.export(original,owner,fixture.type(),code,applied.after().id()).content()).isEqualTo(content);
        assertThat(service.exportVersion(original,owner,fixture.type(),code,3).id()).isEqualTo(applied.after().id());
        var exporter = new io.saasforge.app.metadatarelease.adapter.SandboxPortableArtifactExporter(service, authentication,
                new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
        var artifactKey = new io.saasforge.metadatarelease.core.model.ArtifactKey(fixture.type().name(), owner.scope().name(),
                owner.appId() == null ? null : original.appCode(), null, code);
        var artifact = exporter.export(access(original.appId()), new io.saasforge.metadatarelease.core.model.ExportRequest(artifactKey, applied.after().id(), "sandbox"));
        assertThat(artifact.ref().version()).isEqualTo("3");
        assertThat(artifact.ref().version()).isNotEqualTo(applied.after().id().toString());
        assertThat(artifact.payloadJson()).doesNotContain("fixture-provider", "target.invalid", "fixture-secret");
        assertThat(exporter.exportDependency(access(original.appId()), artifact.ref())).isEqualTo(artifact);
        if (fixture.type() == Type.SANDBOX_PROVIDER_ROUTE) {
            var resolver = new io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver(service, repository, providers);
            var bindingScope = new io.saasforge.metadatarelease.core.model.BindingScope(access(original.appId()), owner, "metadata-release:binding:read");
            var requirement = artifact.environmentRequirements().getFirst();
            var selected = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(
                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.SANDBOX_ROUTE, owner, code, "3");
            assertThat(resolver.resolve(bindingScope, requirement, selected).value()).isEqualTo(selected);
            assertThat(resolver.resolveContent(bindingScope, requirement, selected)).isEqualTo(content);
            var foreign = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(selected.kind(),
                    new NativeMetadataOwner(MetadataScope.APP, original.appId() == 1L ? 2L : 1L, null), code, "3");
            assertThatThrownBy(() -> resolver.resolve(bindingScope, requirement, foreign)).isInstanceOf(RuntimeException.class);
        }

        assertThatThrownBy(() -> exporter.export(access(original.appId()), new io.saasforge.metadatarelease.core.model.ExportRequest(artifactKey, 3L, "sandbox")))
                .isInstanceOf(RuntimeException.class);

        assertThatThrownBy(()->service.export(original,owner,fixture.type(),code,3L)).isInstanceOf(RuntimeException.class);
        if(owner.appId()!=null) {
            long other=owner.appId()==1?2L:1L;
            assertThatThrownBy(()->service.export(context(other),new NativeMetadataOwner(MetadataScope.APP,other,null),fixture.type(),code,applied.after().id()))
                    .isInstanceOf(RuntimeException.class);
        }
        verifyNativeProtocol(fixture, artifact, exporter);
        var prior=service.installationBeforeProjection(original,prepared,applied.after().id());
        assertThat(prior.content()).isNull();
        var restored=transactions.execute(status->service.restore(original,prepared,applied.after().id(),applied.after(),prior));
        assertThat(restored.withdrawn()).isTrue();assertThat(service.projection(restored)).isEqualTo(prior);
        assertThat(restored.id()).isEqualTo(applied.after().id());assertThat(restored.counter()).isEqualTo(applied.after().counter()+1);
        assertThat(service.export(original,owner,fixture.type(),code,restored.id()).content().enabled()).isFalse();
        assertThatThrownBy(()->transactions.execute(status->service.restore(original,prepared,restored.id(),restored,prior))).isInstanceOf(RuntimeException.class);
        assertThat(service.inspect(original,owner,content)).isEqualTo(restored);
    }
    @ParameterizedTest @MethodSource("fixtures")
    void databaseRejectsImmutableFixedVersionContentMutation(Fixture fixture) {
        var owner=fixture.owner();var original=context(owner.appId()==null?1L:owner.appId());
        var code="sandbox_immutable_"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var content=content(original,owner,fixture.type(),code);var before=service.inspect(original,owner,content);
        var prepared=service.prepare(original,owner,new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1,"b".repeat(64)),content);
        var applied=transactions.execute(status->service.publish(original,prepared,before));
        String sql=switch(fixture.type()) {
            case SANDBOX_TEMPLATE -> "update sandbox_template set template_snapshot='{}' where id=?";
            case SANDBOX_PROFILE -> "update sandbox_profile set ttl_seconds=601 where id=?";
            case SANDBOX_PROVIDER_ROUTE -> "update sandbox_provider_route set route_snapshot='{\"changed\":true}' where id=?";
        };
        assertThatThrownBy(()->jdbc.update(sql,applied.after().id())).isInstanceOf(org.springframework.dao.DataAccessException.class).rootCause().hasMessageContaining("Sandbox published configuration content is immutable");
        assertThat(service.inspect(original,owner,content)).isEqualTo(applied.after());
    }
    @org.junit.jupiter.api.Test
    void routePreparationRejectsChangedTemplateRevisionEvenAfterItIsEnabledAgain() {
        var owner=new NativeMetadataOwner(MetadataScope.APP,1L,null);var original=context(1);
        var code="route_revision_"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var route=(SandboxConfigurationInstallationService.ProviderRoute)content(original,owner,Type.SANDBOX_PROVIDER_ROUTE,code);
        var before=service.inspect(original,owner,route);
        var prepared=service.prepare(original,owner,new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1,"c".repeat(64)),route);
        var actor=new SandboxConfigurationService.SandboxConfigActor(original.actor().actorType(),original.actor().actorId());
        transactions.executeWithoutResult(status->configurations.publishTemplate(new SandboxConfigurationService.PublishTemplateCommand(1L,MetadataScope.APP,
                route.templateCode(),route.templateVersion(),TEMPLATE,false,0L,actor)));
        transactions.executeWithoutResult(status->configurations.publishTemplate(new SandboxConfigurationService.PublishTemplateCommand(1L,MetadataScope.APP,
                route.templateCode(),route.templateVersion(),TEMPLATE,true,1L,actor)));
        assertThatThrownBy(()->transactions.execute(status->service.publish(original,prepared,before))).isInstanceOf(RuntimeException.class);
        assertThat(service.inspect(original,owner,route)).isEqualTo(before);
    }
    private void verifyNativeProtocol(Fixture fixture, PortableArtifact source, SandboxPortableArtifactExporter exporter) {
        var owner = fixture.owner(); var access = access(owner.appId() == null ? 1L : owner.appId());
        var targetCode = "sandbox_install_" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var portable = SandboxPortableContent.decode(source.payloadJson());
        var target = switch (portable) {
            case SandboxPortableContent.Template v -> new SandboxPortableContent.Template(targetCode, v.version(), v.spec(), v.enabled());
            case SandboxPortableContent.Profile v -> new SandboxPortableContent.Profile(targetCode, v.version(), v.ttlSeconds(), v.networkAllowed(), v.backgroundProcessAllowed(), v.enabled());
            case SandboxPortableContent.Route v -> new SandboxPortableContent.Route(targetCode, v.version(), v.configurationLogicalKey(), v.configurationFields(), v.requiredProtocolVersion(), v.enabled());
        };
        var json = new PortableArtifactJson();
        var key = new ArtifactKey(fixture.type().name(), owner.scope().name(), owner.appId() == null ? null : access.appCode(), null, targetCode);
        var payload = SandboxPortableContent.encode(target);
        var localRequirements = source.environmentRequirements().stream().map(requirement ->
                new io.saasforge.metadatarelease.core.model.EnvironmentRequirement(((SandboxPortableContent.Route) target).configurationLogicalKey(),
                        requirement.kind(), requirement.contractJson(), requirement.contractDigest())).toList();
        var requirements = io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(key, "sandbox-protocol", "3", localRequirements);
        var digest = json.artifactDigest(key, "sandbox-protocol", "3", 1, payload, List.of(), requirements, List.of(), List.of());
        var artifact = new PortableArtifact(new ArtifactRef(key, "sandbox-protocol", "3", digest), 1, payload, List.of(), requirements, List.of(), List.of());
        var roots = List.of(artifact.ref()); var artifacts = List.of(artifact); var bundleCode = "sandbox-" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var bundle = new ReleaseBundle(2, bundleCode, roots, artifacts, json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleCode, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, "sandbox-protocol"), bundle, bundleCode, "Native sandbox protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var resolver = new SandboxRouteBindingResolver(service, repository, providers);
        var bindings = new java.util.LinkedHashMap<String, BindingSnapshot>();
        if (portable instanceof SandboxPortableContent.Route) {
            var requirement = artifact.environmentRequirements().getFirst();
            var value = new BindingValue.CodeReference(BindingValue.Kind.SANDBOX_ROUTE, owner, source.ref().key().resourceCode(), "3");
            var resolved = resolver.resolve(new BindingScope(access, owner, "metadata-release:binding:read"), requirement, value);
            bindings.put(requirement.logicalKey(), new BindingSnapshot(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, requirement.logicalKey(), resolved, json.digestValue(resolved)));
        }
        var material = InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), access.appId(), 1L, receipt.installationId(), 1, artifact, owner, Map.of(), bindings, Map.of(), access.actor(), access.actor(), Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor = new SandboxMetadataContributor(fixture.type(), service, exporter, resolver, configurations, installationMaterials, json, Clock.systemUTC());
        var ready = contributor.prepare(new InstallScope(access, receipt.installationId(), 1), new InstallInput(material, Optional.empty()));
        assertThat(ready.validation().valid()).isTrue(); assertThat(ready.candidate()).isNull();
        var scope = new InstallScope(access, receipt.installationId(), 1);
        var expired = new SandboxMetadataContributor(fixture.type(), service, exporter, resolver, configurations, installationMaterials, json,
                Clock.fixed(Instant.now().plusSeconds(601), java.time.ZoneOffset.UTC));
        assertThat(expired.verify(scope, ready).valid()).isFalse();
        if (fixture.type() == Type.SANDBOX_PROVIDER_ROUTE) {
            var forged = new io.saasforge.metadatarelease.core.model.PreparedArtifact(ready.material(), ready.mode(), null,
                    Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION), ready.evidence(), ready.validation());
            assertThat(contributor.verify(scope, forged).valid()).isFalse();
        }

        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access.actor(), Instant.now()));
        var plan = contributor.preview(access, receipt.installationId(), ready, Map.of()); assertThat(plan.findings()).isEmpty();
        var applied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), plan, contributor.lockHead(access, plan), Map.of()));
        assertThat(applied.nativeVersion().versionId()).isPositive();
        var appliedView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, Map.of(artifact.ref(), plan), Map.of(),
                Map.of(artifact.ref(), applied.nativeVersion()), Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(access, appliedView).valid()).isTrue();
        var revert = contributor.previewRevert(access, applied, applied.after(), Map.of(), java.util.Map.of()); assertThat(revert.findings()).isEmpty();
        var reverted = transactions.execute(status -> contributor.revert(access, receipt.installationId(), revert, contributor.lockRevertHead(access, revert), Map.of()));
        var restoredView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT, Map.of(), Map.of(artifact.ref(), revert),
                Map.of(artifact.ref(), reverted.nativeVersion()), Map.of(plan.key(), reverted.after()));
        assertThat(contributor.validateFinalState(access, restoredView).valid()).isTrue();
        var installedContent = service.export(access.securityContext(), owner, fixture.type(), targetCode, reverted.nativeVersion().versionId()).content();
        assertThat(service.projection(service.inspect(access.securityContext(), owner, installedContent)).content()).isNull();
    }
    private SandboxConfigurationInstallationService.Content content(io.saasforge.security.SecurityContext original,NativeMetadataOwner owner,Type type,String code) {
        return switch(type) {
            case SANDBOX_TEMPLATE -> new SandboxConfigurationInstallationService.Template(code,3,TEMPLATE,true);
            case SANDBOX_PROFILE -> new SandboxConfigurationInstallationService.Profile(code,3,600,false,true,true);
            case SANDBOX_PROVIDER_ROUTE -> {
                var scope=owner.scope();var templateCode="template_"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
                transactions.executeWithoutResult(status->configurations.publishTemplate(new SandboxConfigurationService.PublishTemplateCommand(original.appId(),scope,
                        templateCode,1,TEMPLATE,true,0L,new SandboxConfigurationService.SandboxConfigActor(original.actor().actorType(),original.actor().actorId()))));
                yield new SandboxConfigurationInstallationService.ProviderRoute(code,3,scope,templateCode,1,"fixture-provider","v1","{}",true);
            }
        };
    }
}
