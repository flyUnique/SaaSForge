package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@org.springframework.boot.autoconfigure.ImportAutoConfiguration({io.saasforge.ai.autoconfigure.AiPromptInstallationPersistenceAutoConfiguration.class,
        io.saasforge.ai.autoconfigure.AiPromptInstallationAutoConfiguration.class,
        io.saasforge.app.metadatarelease.config.AiPromptSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.AiPromptContributorConfiguration.class})
@org.springframework.context.annotation.Import(AiPromptOwnedApplicationPostgresTest.ModelConfiguration.class)
class AiPromptOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class ModelConfiguration {
        @org.springframework.context.annotation.Bean
        io.saasforge.ai.port.AiModelProfileRegistry installationModelProfiles() {
            return new io.saasforge.ai.adapter.config.PropertiesAiModelProfileRegistry(properties());
        }
        @org.springframework.context.annotation.Bean
        io.saasforge.ai.port.AiModelProfileCapabilityResolver installationModelCapabilities(io.saasforge.ai.port.AiModelProfileRegistry profiles) {
            var provider=new io.saasforge.ai.port.AiModelProvider() {
                public String providerCode(){return "explicit-test-provider";}
                public java.util.Set<io.saasforge.ai.port.AiProviderCapability> capabilities(){return java.util.Set.of(io.saasforge.ai.port.AiProviderCapability.MULTI_MESSAGE);}
                public io.saasforge.ai.port.AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request){throw new IllegalStateException("EXTERNAL_INFERENCE_NOT_PART_OF_METADATA_TEST");}
            };
            return new io.saasforge.ai.application.DefaultAiModelProfileCapabilityResolver(profiles,java.util.List.of(provider));
        }
        @org.springframework.context.annotation.Bean
        io.saasforge.ai.port.AiModelDeploymentRevisionPort installationModelDeployment() {
            return new io.saasforge.ai.adapter.config.PropertiesAiModelDeploymentRevision(properties());
        }
        private static io.saasforge.ai.autoconfigure.AiProperties properties() {
            var properties=new io.saasforge.ai.autoconfigure.AiProperties();properties.setEnabled(true);properties.setProvider("explicit-test-provider");
            properties.setProtocol(io.saasforge.ai.autoconfigure.AiProperties.PROTOCOL_MANAGED_FUNCTION);properties.getManagedFunction().setFunctionCode("explicit-metadata-fixture");
            var model=new io.saasforge.ai.autoconfigure.AiProperties.ModelProfile();model.setModel("configured-model");model.setMaxInputTokens(8000);model.setMaxOutputTokens(4096);
            properties.setModelProfiles(Map.of("metadata-model",model));return properties;
        }
    }
    @Autowired AiPromptInstallationService service;
    @Autowired io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter sourceExporter;
    @Autowired io.saasforge.app.metadatarelease.adapter.AiPromptMetadataContributor installedContributor;
    @Autowired AiPromptTemplateRepository templates;
    @Autowired AiUseCaseRepository useCases;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.ai.port.AiModelProfileRegistry modelProfiles;
    @Autowired io.saasforge.iam.port.IamAccessRepository permissions;
    @Autowired io.saasforge.ai.port.AiModelProfileCapabilityResolver capabilities;
    @Autowired io.saasforge.ai.port.AiModelDeploymentRevisionPort deployments;
    @Autowired io.saasforge.ai.port.AiModelProfileCatalogRepository modelCatalog;
    @Autowired io.saasforge.iam.application.IamPermissionBindingCatalog permissionCatalog;
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.InstallationMaterialRepository materials;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.ai.application.AiUseCaseManagementApplicationService management;
    private static long id(){return com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();}

    @ParameterizedTest @MethodSource("owners")
    void firstPublicationOverAuthorConfigurationRestoresUnpublishedConfiguration(long app,String scope) {
        var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.valueOf(scope),app,"TENANT".equals(scope)?1L:null);var code="AI_AUTHOR_"+id();
        var root=new io.saasforge.ai.core.AiUseCase(id(),app,owner.tenantId(),code,AiExecutionMode.SYNC,false,null,"metadata-model",7,false,1L,1L,Instant.now(),Instant.now(),0L);
        var draft=new AiPromptTemplate(id(),app,owner.tenantId(),code,7,"Author draft","Author input","{}","{}",new BigDecimal("0.2"),100,
                AiPromptTemplate.Status.DRAFT,1L,1L,Instant.now(),Instant.now(),0L);
        transactions.executeWithoutResult(status->{useCases.insert(root);templates.insert(draft);});
        var before=service.inspect(original,owner,code);var oldProjection=service.projection(before);
        var prepared=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"First publication",true,"metadata-model"));
        var applied=transactions.execute(status->service.publish(original,prepared,before));
        assertThat(applied.prompt().templateVersion()).isEqualTo(8);
        var restored=transactions.execute(status->service.restore(original,prepared,applied.prompt().id(),applied.after(),oldProjection));
        assertThat(service.projection(restored)).isEqualTo(oldProjection);
        assertThat(restored.withdrawn()).isFalse();assertThat(restored.selectedPrompt()).isNull();
        var actual=useCases.findByScope(app,owner.tenantId(),code).orElseThrow();
        assertThat(actual.id()).isEqualTo(root.id());assertThat(actual.activeTemplateVersion()).isEqualTo(7);
        assertThat(actual.enabled()).isFalse();assertThat(actual.allowRawInput()).isFalse();assertThat(actual.requiredSensitivePermission()).isNull();
        assertThat(templates.findExactById(app,owner.tenantId(),code,draft.id()).orElseThrow()).isEqualTo(draft);
        assertThat(templates.findExactById(app,owner.tenantId(),code,applied.prompt().id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs={1,2})
    void nativeHeadRemainsBoundedAndDetectsDraftContentDrift(long app) {
        var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.APP,app,null);var code="AI_HISTORY_"+id();
        var prepared=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Current",false,"metadata-model"));
        transactions.executeWithoutResult(status->service.publish(original,prepared,service.inspect(original,owner,code)));
        Long draftId=id();
        for(int ordinal=2;ordinal<=33;ordinal++) {
            var draft=new AiPromptTemplate(ordinal==2?draftId:id(),app,null,code,ordinal,"x".repeat(36_000),"y".repeat(36_000),"{}","{}",new BigDecimal("0.2"),100,
                    AiPromptTemplate.Status.DRAFT,1L,1L,Instant.now(),Instant.now(),0L);
            transactions.executeWithoutResult(status->templates.insert(draft));
        }
        var before=service.inspect(original,owner,code);
        assertThat(AiPromptInstallationService.encode(before).getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(16_384);
        var next=service.prepare(original,owner,new NativeInstallationReference(id(),1,"b".repeat(64)),content(code,"Next",false,"metadata-model"));
        jdbc.update("update ai_prompt_template set system_prompt_template='changed draft' where id=?",draftId);
        var after=service.inspect(original,owner,code);
        assertThat(service.stateDigest(after)).isNotEqualTo(service.stateDigest(before));
        assertThatThrownBy(()->transactions.execute(status->service.publish(original,next,before))).isInstanceOf(RuntimeException.class);
        assertThat(templates.findByScope(app,null,code,1).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.ACTIVE);
    }

    @ParameterizedTest @MethodSource("owners")
    void appSourceCannotExportTenantPrivatePermission(long app,String scope) {
        var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.valueOf(scope),app,"TENANT".equals(scope)?1L:null);var code="AI_PERMISSION_"+id();
        var prepared=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Sensitive",true,"metadata-model"));
        var published=transactions.execute(status->service.publish(original,prepared,service.inspect(original,owner,code)));
        var originalPermission=permissions.findPermissionByCode(1L,app,"metadata-release:bundle:read").orElseThrow();
        var privatePermission=new io.saasforge.iam.core.access.IamPermission(1L,app,io.saasforge.metadata.MetadataScope.TENANT,id(),
                originalPermission.permissionCode(),originalPermission.permissionName(),originalPermission.permissionType(),originalPermission.resourceCode(),originalPermission.actionCode(),
                originalPermission.status(),originalPermission.apiKeyEnabled(),originalPermission.apiKeyRiskLevel(),originalPermission.description(),originalPermission.createdAt(),originalPermission.updatedAt(), MetadataMaintenanceActor.system("fixture:AiPromptOwnedApplicationPostgresTest"), MetadataMaintenanceActor.system("fixture:AiPromptOwnedApplicationPostgresTest"), 0L);
        var privateCatalog=org.mockito.Mockito.mock(io.saasforge.iam.port.IamAccessRepository.class);
        org.mockito.Mockito.when(privateCatalog.findPermissionByCode(1L,app,originalPermission.permissionCode())).thenReturn(java.util.Optional.of(privatePermission));
        var exporter=new io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter(service,authentication,modelProfiles,privateCatalog,new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
        var key=new io.saasforge.metadatarelease.core.model.ArtifactKey("AI_PROMPT",scope,access(app).appCode(),owner.tenantId()==null?null:"admin",code);
        var request=new io.saasforge.metadatarelease.core.model.ExportRequest(key,published.prompt().id(),"ai-permission.test");
        if(scope.equals("APP")) assertThatThrownBy(()->exporter.export(access(app),request)).hasMessage("AI_PROMPT_SOURCE_INVALID");
        else assertThat(exporter.export(access(app),request).environmentRequirements()).hasSize(3);
    }

    @ParameterizedTest @MethodSource("owners")
    void completePromptAndConfigurationAreAtomicAndRestoreByNewVersion(long app,String scope) {
        var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.valueOf(scope),app,"TENANT".equals(scope)?1L:null);var code="AI_"+id();
        var old=content(code,"Original",false,"metadata-model");var empty=service.inspect(original,owner,code);
        var first=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),old);
        assertThat(service.inspect(original,owner,code)).isEqualTo(empty);
        assertThatThrownBy(()->service.publish(original,first,empty)).isInstanceOf(RuntimeException.class);
        var firstApplied=transactions.execute(status->service.publish(original,first,empty));
        var firstPrompt=firstApplied.prompt();assertThat(firstPrompt.status()).isEqualTo(AiPromptTemplate.Status.ACTIVE);
        var draft=new AiPromptTemplate(id(),app,owner.tenantId(),code,77,"Author draft","Author input","{}","{}",new BigDecimal("0.7"),1234,
                AiPromptTemplate.Status.DRAFT,1L,1L,Instant.now(),Instant.now(),0L);
        transactions.executeWithoutResult(status->templates.insert(draft));
        var before=service.inspect(original,owner,code);
        var changed=content(code,"Changed",true,"metadata-model");
        var second=service.prepare(original,owner,new NativeInstallationReference(id(),1,"b".repeat(64)),changed);
        assertThat(useCases.findByScope(app,owner.tenantId(),code).orElseThrow().allowRawInput()).isFalse();
        assertThat(templates.findExactById(app,owner.tenantId(),code,firstPrompt.id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.ACTIVE);
        var secondApplied=transactions.execute(status->service.publish(original,second,before));
        assertThat(secondApplied.prompt().templateVersion()).isEqualTo(78);
        var runtime=useCases.findEffectiveEnabled(app,original.tenantId(),code).orElseThrow();
        assertThat(runtime.activeTemplateVersion()).isEqualTo(secondApplied.prompt().templateVersion());assertThat(runtime.allowRawInput()).isTrue();
        assertThat(templates.findEffectiveActive(app,original.tenantId(),code,runtime.activeTemplateVersion()).orElseThrow().temperature()).isEqualByComparingTo(new BigDecimal("0.123456789012345678"));
        assertThat(templates.findExactById(app,owner.tenantId(),code,draft.id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.DRAFT);
        var historical=service.export(original,owner,code,firstPrompt.id());
        assertThat(historical.content().prompt().systemPromptTemplate()).isEqualTo("Original system");
        assertThat(historical.content().useCase().allowRawInput()).isTrue();
        assertThat(historical.boundary()).isEqualTo(AiPromptInstallationService.ConfigurationBoundary.CURRENT_USE_CASE_AT_EXPORT);
        var exporter=sourceExporter;
        var key=new io.saasforge.metadatarelease.core.model.ArtifactKey("AI_PROMPT",scope,access(app).appCode(),owner.tenantId()==null?null:"admin",code);
        var exported=exporter.export(access(app),new io.saasforge.metadatarelease.core.model.ExportRequest(key,firstPrompt.id(),"ai-native.test"));
        assertThat(exporter.exportDependency(access(app),exported.ref())).isEqualTo(exported);
        assertThat(exported.environmentRequirements().getFirst().contractJson()).contains("\"minimumInputTokens\":8000");
        assertThat(exported.environmentRequirements()).extracting(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::kind)
                .containsExactlyElementsOf(owner.tenantId()==null?java.util.List.of("MODEL_PROFILE","PERMISSION"):java.util.List.of("MODEL_PROFILE","PERMISSION","TENANT"));
        assertThat(exported.payloadJson()).contains("CURRENT_USE_CASE_AT_EXPORT","Original system","ai.model","ai.sensitive.permission")
                .doesNotContain("metadata-model","metadata-release:bundle:read","createdBy","activeTemplateVersion");
        assertThatThrownBy(()->exporter.export(access(app),new io.saasforge.metadatarelease.core.model.ExportRequest(key,1L,"ai-native.test")))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->service.export(original,new NativeMetadataOwner(MetadataScope.valueOf(scope),app+10,owner.tenantId()),code,firstPrompt.id())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->transactions.execute(status->service.publish(original,second,before))).isInstanceOf(RuntimeException.class);
        var restored=transactions.execute(status->service.restore(original,second,secondApplied.prompt().id(),secondApplied.after(),service.projection(before)));
        var selected=useCases.findEffectiveEnabled(app,original.tenantId(),code).orElseThrow();
        assertThat(selected.allowRawInput()).isFalse();assertThat(selected.activeTemplateVersion()).isGreaterThan(78);
        assertThat(templates.findEffectiveActive(app,original.tenantId(),code,selected.activeTemplateVersion()).orElseThrow().systemPromptTemplate()).isEqualTo("Original system");
        assertThat(templates.findExactById(app,owner.tenantId(),code,firstPrompt.id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
        assertThat(templates.findExactById(app,owner.tenantId(),code,secondApplied.prompt().id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
        assertThat(service.projection(restored)).isEqualTo(service.projection(before));
    }
    @ParameterizedTest @MethodSource("owners")
    void newDefinitionWithdrawalRetainsHistoryAndMissingModelsMakeNoWrites(long app,String scope) {
        var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.valueOf(scope),app,"TENANT".equals(scope)?1L:null);var code="AI_NONE_"+id();
        var empty=service.inspect(original,owner,code);
        assertThatThrownBy(()->service.prepare(original,owner,new NativeInstallationReference(id(),1,"f".repeat(64)),content(code,"Unavailable",false,"missing-model"))).isInstanceOf(RuntimeException.class);
        assertThat(service.inspect(original,owner,code)).isEqualTo(empty);
        var prepared=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Installed",false,"metadata-model"));
        var applied=transactions.execute(status->service.publish(original,prepared,empty));
        var restored=transactions.execute(status->service.restore(original,prepared,applied.prompt().id(),applied.after(),service.projection(empty)));
        assertThat(useCases.findEffectiveEnabled(app,original.tenantId(),code)).isEmpty();
        assertThat(templates.findExactById(app,owner.tenantId(),code,applied.prompt().id())).isPresent();
        assertThat(service.projection(restored)).isEqualTo(service.projection(empty));
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs={1L,2L})
    void withdrawalOfNewTenantOverrideRestoresActualAppSelection(long app) {
        var original=context(app);var code="AI_SHARED_"+id();
        var shared=new NativeMetadataOwner(MetadataScope.APP,app,null);var tenant=new NativeMetadataOwner(MetadataScope.TENANT,app,1L);
        var sharedPrepared=service.prepare(original,shared,new NativeInstallationReference(id(),1,"c".repeat(64)),content(code,"Shared",false,"metadata-model"));
        var sharedApplied=transactions.execute(status->service.publish(original,sharedPrepared,service.inspect(original,shared,code)));
        var empty=service.inspect(original,tenant,code);
        var tenantPrepared=service.prepare(original,tenant,new NativeInstallationReference(id(),1,"d".repeat(64)),content(code,"Tenant",false,"metadata-model"));
        var tenantApplied=transactions.execute(status->service.publish(original,tenantPrepared,empty));
        transactions.executeWithoutResult(status->service.restore(original,tenantPrepared,tenantApplied.prompt().id(),tenantApplied.after(),service.projection(empty)));
        var runtime=useCases.findEffectiveEnabled(app,1L,code).orElseThrow();
        assertThat(runtime.tenantId()).isNull();
        assertThat(templates.findEffectiveActive(app,1L,code,runtime.activeTemplateVersion()).orElseThrow().id()).isEqualTo(sharedApplied.prompt().id());
        assertThat(service.inspect(original,tenant,code).withdrawn()).isTrue();
    }
    @ParameterizedTest @MethodSource("owners")
    void receivedMaterialUsesBothNativeProtocolsAndQualifiedNoneRestoration(long app,String scope) {
        var access=access(app);var original=context(app);var owner=new NativeMetadataOwner(MetadataScope.valueOf(scope),app,"TENANT".equals(scope)?1L:null);
        var code="AI_SOURCE_"+id();var source=service.prepare(original,owner,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Portable "+"x".repeat(36_000),true,"metadata-model"));
        var published=transactions.execute(status->service.publish(original,source,service.inspect(original,owner,code)));
        var json=new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter=sourceExporter;
        var sourceKey=new io.saasforge.metadatarelease.core.model.ArtifactKey("AI_PROMPT",scope,access.appCode(),owner.tenantId()==null?null:"admin",code);
        var exported=exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(sourceKey,published.prompt().id(),"ai-protocol.test"));
        var portable=io.saasforge.app.metadatarelease.adapter.AiPromptPortableContent.decode(exported.payloadJson());var targetCode="AI_TARGET_"+id();
        var targetContent=new io.saasforge.app.metadatarelease.adapter.AiPromptPortableContent(targetCode,portable.executionMode(),portable.allowRawInput(),portable.enabled(),portable.modelLogicalKey(),
                portable.sensitivePermissionLogicalKey(),portable.prompt(),portable.configurationBoundary(),portable.sourcePromptDigest(),portable.sourceConfigurationDigest());
        var targetKey=new io.saasforge.metadatarelease.core.model.ArtifactKey("AI_PROMPT",scope,access.appCode(),sourceKey.tenantCode(),targetCode);
        var payload=json.canonicalJson(targetContent);var origin=exported.ref().originDomain();
        var targetRequirements=io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(targetKey,origin,"1",
                exported.environmentRequirements().stream().map(requirement -> requirement.kind().equals("TENANT")
                        ? io.saasforge.metadatarelease.core.InstallationOwnerResolver.tenantRequirement(targetKey)
                        : new io.saasforge.metadatarelease.core.model.EnvironmentRequirement(requirement.kind().equals("MODEL_PROFILE") ? "ai.model" : "ai.sensitive.permission",
                                requirement.kind(),requirement.contractJson(),requirement.contractDigest())).toList());
        var digest=json.artifactDigest(targetKey,origin,"1",1,payload,java.util.List.of(),targetRequirements,java.util.List.of(),java.util.List.of());
        var artifact=new io.saasforge.metadatarelease.core.model.PortableArtifact(new io.saasforge.metadatarelease.core.model.ArtifactRef(targetKey,origin,"1",digest),1,payload,
                java.util.List.of(),targetRequirements,java.util.List.of(),java.util.List.of());
        var roots=java.util.List.of(artifact.ref());var artifacts=java.util.List.of(artifact);var bundleCode="ai-"+id();
        var bundle=new io.saasforge.metadatarelease.core.model.ReleaseBundle(2,bundleCode,roots,artifacts,json.digestValue(Map.of("schemaVersion",2,"originBundleKey",bundleCode,"roots",roots,"artifacts",artifacts)));
        var receipt=transactions.execute(status->receptions.receive(access,receptions.resolveOrigin(access,origin),bundle,bundleCode,"AI native protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?",app,receipt.installationId());
        var modelResolver=new io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver(modelProfiles,capabilities,deployments,modelCatalog);
        var permissionResolver=new io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver(permissionCatalog);
        var tenantResolver=new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication,apps);
        var bound=new java.util.LinkedHashMap<String,io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for(var requirement:artifact.environmentRequirements()) {
            var bindingScope=new io.saasforge.metadatarelease.core.model.BindingScope(access,requirement.kind().equals("TENANT")?new NativeMetadataOwner(MetadataScope.APP,app,null):owner,"metadata-release:binding:read");
            var resolved=switch(requirement.kind()) {
                case "MODEL_PROFILE" -> modelResolver.resolve(bindingScope,requirement,modelResolver.candidates(bindingScope,requirement,new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0,20,"")).items().getFirst().value());
                case "PERMISSION" -> permissionResolver.resolve(bindingScope,requirement,new io.saasforge.metadatarelease.core.model.BindingValue.PermissionReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.PERMISSION,new NativeMetadataOwner(MetadataScope.GLOBAL,null,null),"metadata-release:bundle:read"));
                case "TENANT" -> tenantResolver.resolve(bindingScope,requirement,new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(owner.tenantId()));
                default -> throw new IllegalStateException("UNEXPECTED_REQUIREMENT");
            };
            bound.put(requirement.logicalKey(),new io.saasforge.metadatarelease.core.model.BindingSnapshot(id(),1,requirement.logicalKey(),resolved,json.digestValue(resolved)));
        }
        var material=io.saasforge.metadatarelease.core.model.InstallationMaterial.create(id(),app,original.tenantId(),receipt.installationId(),1,artifact,owner,Map.of(),bound,Map.of(),access.actor(),access.actor(),Instant.now());
        transactions.executeWithoutResult(status->materials.create(material,io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor=installedContributor;
        var weakContract=json.canonicalJson(Map.of("schemaVersion",1,"inputModalities",java.util.List.of("TEXT"),"requiredCapabilities",java.util.List.of(),"minimumInputTokens",1,"minimumOutputTokens",1));
        var weakRequirement=new io.saasforge.metadatarelease.core.model.EnvironmentRequirement(
                io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(artifact.ref(),"ai.model"),"MODEL_PROFILE",weakContract,json.digest(weakContract));
        var weakRequirements=artifact.environmentRequirements().stream().map(value->value.kind().equals("MODEL_PROFILE")?weakRequirement:value).toList();
        var weakDigest=json.artifactDigest(targetKey,origin,"1",1,payload,java.util.List.of(),weakRequirements,java.util.List.of(),java.util.List.of());
        var weakArtifact=new io.saasforge.metadatarelease.core.model.PortableArtifact(new io.saasforge.metadatarelease.core.model.ArtifactRef(targetKey,origin,"1",weakDigest),1,payload,
                java.util.List.of(),weakRequirements,java.util.List.of(),java.util.List.of());
        assertThat(contributor.validate(new io.saasforge.metadatarelease.core.model.InstallScope(access,receipt.installationId(),1),
                new io.saasforge.metadatarelease.core.model.MetadataValidationInput(weakArtifact,Map.of(),bound)).valid()).isFalse();
        var prepared=contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access,receipt.installationId(),1),new io.saasforge.metadatarelease.core.model.InstallInput(material,java.util.Optional.empty()));
        assertThat(prepared.validation().valid()).isTrue();assertThat(prepared.candidate()).isNull();assertThat(useCases.findByScope(app,owner.tenantId(),targetCode)).isEmpty();
        var expiredContributor = new io.saasforge.app.metadatarelease.adapter.AiPromptMetadataContributor(service, sourceExporter, materials,
                modelProfiles, capabilities, deployments, permissionCatalog, authentication, apps, json,
                java.time.Clock.fixed(Instant.now().plusSeconds(601), java.time.ZoneOffset.UTC), modelCatalog);
        assertThat(expiredContributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1), prepared).valid()).isFalse();
        transactions.executeWithoutResult(status->materials.recordPreparation(prepared,access.actor(),Instant.now()));
        var plan=contributor.preview(access,receipt.installationId(),prepared,Map.of());assertThat(plan.findings()).isEmpty();
        transactions.executeWithoutResult(status->{
            jdbc.update("update sys_permission set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='fixture:AiPromptOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where status<>'DISABLED' and permission_code='metadata-release:bundle:read'");
            assertThat(contributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(access,receipt.installationId(),1),prepared).valid()).isFalse();
            assertThatThrownBy(()->contributor.apply(access,receipt.installationId(),plan,plan.expectedHead(),Map.of())).isInstanceOf(RuntimeException.class);
            assertThat(useCases.findByScope(app,owner.tenantId(),targetCode)).isEmpty();status.setRollbackOnly();
        });
        var applied=transactions.execute(status->contributor.apply(access,receipt.installationId(),plan,contributor.lockHead(access,plan),Map.of()));
        var appliedView=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                Map.of(artifact.ref(),plan),Map.of(),Map.of(artifact.ref(),applied.nativeVersion()),Map.of(plan.key(),applied.after()));
        assertThat(contributor.validateFinalState(access,appliedView).valid()).isTrue();
        assertThat(useCases.findEffectiveEnabled(app,1L,targetCode).orElseThrow().allowRawInput()).isTrue();
        var revert=contributor.previewRevert(access,applied,applied.after(),Map.of(), java.util.Map.of());assertThat(revert.findings()).isEmpty();
        var restored=transactions.execute(status->contributor.revert(access,receipt.installationId(),revert,contributor.lockRevertHead(access,revert),Map.of()));
        var restoredView=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,
                Map.of(),Map.of(artifact.ref(),revert),Map.of(artifact.ref(),restored.nativeVersion()),Map.of(plan.key(),restored.after()));
        assertThat(contributor.validateFinalState(access,restoredView).valid()).isTrue();assertThat(useCases.findEffectiveEnabled(app,1L,targetCode)).isEmpty();
        assertThat(templates.findExactById(app,owner.tenantId(),targetCode,applied.nativeVersion().versionId()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs={1L,2L})
    void tenantConfigurationInheritingAnAppPromptHasQualifiedPublicationAndRestoration(long app) {
        var original=context(app);var code="AI_INHERITED_"+id();var shared=new NativeMetadataOwner(MetadataScope.APP,app,null);var tenant=new NativeMetadataOwner(MetadataScope.TENANT,app,1L);
        var prepared=service.prepare(original,shared,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Inherited",false,"metadata-model"));
        var published=transactions.execute(status->service.publish(original,prepared,service.inspect(original,shared,code)));
        var sharedRoot=published.after().useCase();
        var override=new io.saasforge.ai.core.AiUseCase(id(),app,1L,code,sharedRoot.executionMode(),false,null,sharedRoot.modelProfileCode(),
                sharedRoot.activeTemplateVersion(),true,1L,1L,Instant.now(),Instant.now(),0L);
        transactions.executeWithoutResult(status->useCases.insert(override));
        var before=service.inspect(original,tenant,code);
        assertThat(service.projection(before).content().prompt()).isEqualTo(prepared.content().prompt());
        var changed=service.prepare(original,tenant,new NativeInstallationReference(id(),1,"b".repeat(64)),content(code,"Changed",true,"metadata-model"));
        var applied=transactions.execute(status->service.publish(original,changed,before));
        var restored=transactions.execute(status->service.restore(original,changed,applied.prompt().id(),applied.after(),service.projection(before)));
        assertThat(service.projection(restored)).isEqualTo(service.projection(before));
        var root=useCases.findEffectiveEnabled(app,1L,code).orElseThrow();
        assertThat(templates.findEffectiveActive(app,1L,code,root.activeTemplateVersion()).orElseThrow().systemPromptTemplate()).isEqualTo("Inherited system");
        assertThat(templates.findExactById(app,null,code,published.prompt().id()).orElseThrow()).isEqualTo(published.prompt());
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs={1L,2L})
    void ordinaryOverrideRemovalKeepsPublishedHistoryAndCanCreateANewOverride(long app) {
        var original=context(app);var code="AI_REMOVE_"+id();var shared=new NativeMetadataOwner(MetadataScope.APP,app,null);var tenant=new NativeMetadataOwner(MetadataScope.TENANT,app,1L);
        var appPrepared=service.prepare(original,shared,new NativeInstallationReference(id(),1,"a".repeat(64)),content(code,"Shared",false,"metadata-model"));
        transactions.executeWithoutResult(status->service.publish(original,appPrepared,service.inspect(original,shared,code)));
        var empty=service.inspect(original,tenant,code);var tenantPrepared=service.prepare(original,tenant,new NativeInstallationReference(id(),1,"b".repeat(64)),content(code,"Tenant",false,"metadata-model"));
        var applied=transactions.execute(status->service.publish(original,tenantPrepared,empty));
        var withdrawn=transactions.execute(status->service.restore(original,tenantPrepared,applied.prompt().id(),applied.after(),service.projection(empty)));
        management.deleteTenantOverride(original,code,withdrawn.useCase().versionNo());
        assertThat(useCases.findByScope(app,1L,code)).isEmpty();
        assertThat(templates.findExactById(app,1L,code,applied.prompt().id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
        assertThat(useCases.findEffectiveEnabled(app,1L,code).orElseThrow().tenantId()).isNull();
        management.createTenantOverride(original,code);
        var draft=templates.listVisible(app,1L,code).stream().filter(value->Long.valueOf(1L).equals(value.tenantId()) && value.status()==AiPromptTemplate.Status.DRAFT).findFirst().orElseThrow();
        assertThat(draft.templateVersion()).isGreaterThan(applied.prompt().templateVersion());
        var root=useCases.findByScope(app,1L,code).orElseThrow();management.activate(original,code,draft.templateVersion(),root.versionNo(),draft.versionNo());
        assertThat(useCases.findEffectiveEnabled(app,1L,code).orElseThrow().activeTemplateVersion()).isEqualTo(draft.templateVersion());
        assertThat(templates.findExactById(app,1L,code,applied.prompt().id()).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.RETIRED);
    }
    private static AiPromptInstallationService.Content content(String code,String prefix,boolean raw,String model) {
        return new AiPromptInstallationService.Content(new AiPromptInstallationService.UseCaseDefinition(code,AiExecutionMode.values()[0],raw,
                raw?"metadata-release:bundle:read":null,model,true),new AiPromptInstallationService.PromptDefinition(prefix+" system",prefix+" user","{\"type\":\"object\"}",
                "{\"type\":\"object\"}",new BigDecimal("0.123456789012345678"),2048));
    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> owners(){return java.util.stream.Stream.of(
            org.junit.jupiter.params.provider.Arguments.of(1L,"APP"),org.junit.jupiter.params.provider.Arguments.of(2L,"APP"),
            org.junit.jupiter.params.provider.Arguments.of(1L,"TENANT"),org.junit.jupiter.params.provider.Arguments.of(2L,"TENANT"));}
}
