package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@org.springframework.boot.autoconfigure.ImportAutoConfiguration({io.saasforge.iam.autoconfigure.IamInitializationInstallationAutoConfiguration.class,
        io.saasforge.app.metadatarelease.config.IamInitializationSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.IamInitializationContributorConfiguration.class})
class IamInitializationOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    private static long id() { return com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(); }
    @Autowired io.saasforge.app.metadatarelease.adapter.IamInitializationMetadataContributor contributor;
    @Autowired io.saasforge.metadatarelease.core.EnvironmentBindingRegistry bindingRegistry;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired IamInitializationInstallationService service;
    @Autowired IamTenantAppInitializationService management;
    @Autowired IamTenantAppInitializationRepository repository;
    @Autowired io.saasforge.iam.port.IamAccessRepository permissions;

    @ParameterizedTest @ValueSource(longs={1,2})
    void exactCodePublishesFullContentSeparatelyFromExecutionAndRestoresNamespace(long app) {
        var original=context(app); var owner=new NativeMetadataOwner(MetadataScope.APP,app,null);
        var old=management.createTemplate(new CreateTenantAppInitializationTemplateCommand(original,app,"OLD_"+id(),"Old definition","Old description"));
        var oldVersion=management.publishTemplateVersion(new PublishTenantAppInitializationVersionCommand(original,old.templateId(),"Old publication",List.of(),List.of(),List.of(),List.of()));
        var oldCurrent=repository.findExactTemplate(app,old.templateId()).orElseThrow();
        var code="IMPORTED_"+id();
        var content=new IamInitializationInstallationService.Content(code,"Installed name","Installed description","Frozen version",List.of(
                new IamTenantAppInitializationRoleDefinition("MEMBER","Member","INTERNAL","Member role")),List.of(),List.of(
                new IamTenantAppInitializationRolePermissionGrantDefinition("MEMBER","metadata-release:bundle:read")),List.of());
        var before=service.inspect(original,owner,code);
        var prepared=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content);
        assertThat(service.inspect(original,owner,code)).isEqualTo(before);
        assertThat(repository.findActiveTemplateByAppId(app)).contains(oldCurrent);
        var executions=jdbc.queryForObject("select count(*) from sys_tenant_app_initialization_execution where app_id=?",Long.class,app);
        assertThatThrownBy(()->service.publish(original,prepared,before)).isInstanceOf(RuntimeException.class);
        var applied=transactions.execute(status->service.publish(original,prepared,before));
        var current=repository.findActiveTemplateByAppId(app).orElseThrow();
        assertThat(current.templateCode()).isEqualTo(code);
        assertThat(current.templateName()).isEqualTo(content.templateName());
        assertThat(current.templateId()).isNotEqualTo(old.templateId());
        assertThat(repository.findExactTemplate(app,old.templateId()).orElseThrow().status()).isEqualTo(IamTenantAppInitializationTemplateStatus.DISABLED);
        assertThat(service.export(original,owner,code,applied.version().versionId()).content()).isEqualTo(content);
        var json=new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter=new io.saasforge.app.metadatarelease.adapter.IamInitializationPortableArtifactExporter(service,permissions,json);
        var access=access(app);var key=new io.saasforge.metadatarelease.core.model.ArtifactKey("IAM_INITIALIZATION_TEMPLATE","APP",access.appCode(),null,code);
        var exported=exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(key,applied.version().versionId(),"native-iam.test"));
        assertThat(exporter.exportDependency(access,exported.ref())).isEqualTo(exported);
        assertThat(exported.environmentRequirements()).extracting(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::kind).containsExactly("PERMISSION");
        assertThat(exported.payloadJson()).doesNotContain("activeVersionId","createdBy","publishedAt").contains("Installed name","iam.permission.0");
        assertThatThrownBy(()->exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(key,applied.version().versionNo(),"native-iam.test"))).isInstanceOf(RuntimeException.class);
        var portable=io.saasforge.app.metadatarelease.adapter.IamInitializationPortableContent.decode(exported.payloadJson());
        var rebuilt=portable.toDefinition(java.util.Map.of("iam.permission.0",new io.saasforge.metadatarelease.core.model.BindingValue.PermissionReference(
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.PERMISSION,new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),"metadata-release:bundle:read")));
        assertThat(rebuilt).isEqualTo(content);
        assertThatThrownBy(()->portable.toDefinition(java.util.Map.of())).isInstanceOf(RuntimeException.class);
        assertThat(repository.findExactVersion(app,current.templateId(),applied.version().versionId()).orElseThrow().roles()).isEqualTo(content.roles());
        assertThatThrownBy(()->jdbc.update("update sys_tenant_app_initialization_template_version set role_definitions='[]'::jsonb where app_id=? and id=?",app,applied.version().versionId()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("immutable");
        assertThatThrownBy(()->jdbc.update("delete from sys_tenant_app_initialization_publication where app_id=? and version_id=?",app,applied.version().versionId()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("immutable");
        assertThat(repository.findExactVersion(app+10,current.templateId(),applied.version().versionId())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from sys_tenant_app_initialization_execution where app_id=?",Long.class,app)).isEqualTo(executions);
        assertThatThrownBy(()->transactions.execute(status->service.publish(original,prepared,before))).isInstanceOf(RuntimeException.class);
        transactions.executeWithoutResult(status->service.restore(original,prepared,applied.version().versionId(),applied.after(),service.projection(before)));
        assertThat(repository.findActiveTemplateByAppId(app).orElseThrow().templateId()).isEqualTo(old.templateId());
        assertThat(repository.findActiveVersionByAppId(app).orElseThrow().versionId()).isEqualTo(oldVersion.versionId());
        var targetCode="GENERIC_"+id();
        var targetPortable=new io.saasforge.app.metadatarelease.adapter.IamInitializationPortableContent(targetCode,portable.templateName(),portable.description(),
                portable.versionDescription(),portable.roles(),portable.dataScopes(),portable.permissionGrants(),portable.scopeGrants());
        var targetKey=new io.saasforge.metadatarelease.core.model.ArtifactKey(key.resourceType(),"APP",access.appCode(),null,targetCode);
        var targetPayload=json.canonicalJson(targetPortable);var origin=exported.ref().originDomain();
        var targetRequirements=io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(targetKey,origin,"1",
                exported.environmentRequirements().stream().map(requirement -> new io.saasforge.metadatarelease.core.model.EnvironmentRequirement(
                        "iam.permission.0",requirement.kind(),requirement.contractJson(),requirement.contractDigest())).toList());
        var targetDigest=json.artifactDigest(targetKey,origin,"1",1,targetPayload,List.of(),targetRequirements,List.of(),List.of());
        var targetArtifact=new io.saasforge.metadatarelease.core.model.PortableArtifact(new io.saasforge.metadatarelease.core.model.ArtifactRef(targetKey,origin,"1",targetDigest),
                1,targetPayload,List.of(),targetRequirements,List.of(),List.of());
        var roots=List.of(targetArtifact.ref());var artifacts=List.of(targetArtifact);var bundleKey="iam-"+id();
        var bundle=new io.saasforge.metadatarelease.core.model.ReleaseBundle(2,bundleKey,roots,artifacts,
                json.digestValue(java.util.Map.of("schemaVersion",2,"originBundleKey",bundleKey,"roots",roots,"artifacts",artifacts)));
        var receipt=transactions.execute(status->receptions.receive(access,receptions.resolveOrigin(access,origin),bundle,bundleKey,"IAM fixture"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?",app,receipt.installationId());
        var requirement=targetArtifact.environmentRequirements().getFirst();
        var resolved=bindingRegistry.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access,owner,"metadata-release:binding:read"),requirement,
                new io.saasforge.metadatarelease.core.model.BindingValue.PermissionReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.PERMISSION,
                        new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),"metadata-release:bundle:read"));
        var binding=new io.saasforge.metadatarelease.core.model.BindingSnapshot(id(),1,requirement.logicalKey(),resolved,json.digestValue(resolved));
        var material=io.saasforge.metadatarelease.core.model.InstallationMaterial.create(id(),app,original.tenantId(),receipt.installationId(),1,targetArtifact,owner,
                java.util.Map.of(),java.util.Map.of(requirement.logicalKey(),binding),java.util.Map.of(),access.actor(),access.actor(),java.time.Instant.now());
        transactions.executeWithoutResult(status->installationMaterials.create(material,io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var preparation=contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access,receipt.installationId(),1),
                new io.saasforge.metadatarelease.core.model.InstallInput(material,java.util.Optional.empty()));
        assertThat(preparation.validation().valid()).isTrue();
        assertThat(preparation.candidate()).isNull();
        transactions.executeWithoutResult(status->installationMaterials.recordPreparation(preparation,access.actor(),java.time.Instant.now()));
        var plan=contributor.preview(access,receipt.installationId(),preparation,java.util.Map.of());
        assertThat(plan.findings()).isEmpty();assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REPLACE);
        assertThat(plan.expectedHead()).isInstanceOf(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ScopedAbsentHead.class);
        var installed=transactions.execute(status->contributor.apply(access,receipt.installationId(),plan,contributor.lockHead(access,plan),MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(repository.findActiveTemplateByAppId(app).orElseThrow().templateCode()).isEqualTo(targetCode);
        var revert=contributor.previewRevert(access,installed,installed.after(),java.util.Map.of(), java.util.Map.of());
        assertThat(revert.findings()).isEmpty();
        var reverted=transactions.execute(status->contributor.revert(access,receipt.installationId(),revert,contributor.lockRevertHead(access,revert),MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(repository.findActiveTemplateByAppId(app).orElseThrow().templateId()).isEqualTo(old.templateId());
        var view=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,java.util.Map.of(),java.util.Map.of(targetArtifact.ref(),revert),
                java.util.Map.of(targetArtifact.ref(),reverted.nativeVersion()),java.util.Map.of(plan.key(),reverted.after()));
        assertThat(contributor.validateFinalState(access,view).valid()).isTrue();

        var withdrawn=repository.findExactTemplate(app,current.templateId()).orElseThrow();
        assertThat(withdrawn.status()).isEqualTo(IamTenantAppInitializationTemplateStatus.WITHDRAWN);
        assertThat(withdrawn.activeVersionId()).isNull();
        assertThat(repository.findExactVersion(app,current.templateId(),applied.version().versionId())).isPresent();
        assertThat(service.export(original,owner,code,applied.version().versionId()).content()).isEqualTo(content);
        assertThat(jdbc.queryForObject("select count(*) from sys_tenant_app_initialization_execution where app_id=?",Long.class,app)).isEqualTo(executions);
    }

    @ParameterizedTest @ValueSource(longs={1,2})
    void publicationOnlyDoesNotSelectAChangedTemplateUntilExplicitActivation(long app) {
        var original=context(app);
        var template=management.createTemplate(new CreateTenantAppInitializationTemplateCommand(original,app,"SEPARATE_"+id(),"Separate publication","Description"));
        var before=repository.findActiveTemplateByAppId(app);
        var version=management.publishVersionOnly(new PublishTenantAppInitializationVersionCommand(original,template.templateId(),"Frozen",List.of(),List.of(),List.of(),List.of()));
        assertThat(repository.findActiveTemplateByAppId(app)).isEqualTo(before);
        assertThat(repository.findExactTemplate(app,template.templateId()).orElseThrow().activeVersionId()).isNull();
        management.activateTemplateVersion(original,template.templateId(),version.versionId());
        assertThat(repository.findActiveTemplateByAppId(app).orElseThrow().templateId()).isEqualTo(template.templateId());
        assertThat(repository.findActiveVersionByAppId(app).orElseThrow()).isEqualTo(version);
    }
}
