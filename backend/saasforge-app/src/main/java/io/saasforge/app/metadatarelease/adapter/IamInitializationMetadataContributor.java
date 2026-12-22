package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamInitializationInstallationService.Prepared;
import io.saasforge.iam.application.IamInitializationInstallationService.Projection;
import io.saasforge.iam.application.IamInitializationInstallationService.State;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.EnvironmentBindingRegistry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ScopedAbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Native IAM publication and App-wide selection are one reviewed action, with separately qualified target bindings. */
public final class IamInitializationMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final IamInitializationInstallationService service;
    private final IamInitializationPortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final EnvironmentBindingRegistry bindings;
    private final PermissionBindingResolver permissions;
    private final PortableArtifactJson json;
    private final Clock clock;
    public IamInitializationMetadataContributor(IamInitializationInstallationService service,IamInitializationPortableArtifactExporter exporter,
            InstallationMaterialRepository materials,EnvironmentBindingRegistry bindings,IamPermissionBindingCatalog catalog,PortableArtifactJson json,Clock clock) {
        this.service=Objects.requireNonNull(service);this.exporter=Objects.requireNonNull(exporter);this.materials=Objects.requireNonNull(materials);
        this.bindings=Objects.requireNonNull(bindings);this.permissions=new PermissionBindingResolver(catalog);this.json=Objects.requireNonNull(json);this.clock=Objects.requireNonNull(clock);
    }
    @Override public String resourceType(){return "IAM_INITIALIZATION_TEMPLATE";}
    @Override public String contractVersion(){return "1";}
    @Override public int lockOrder(){return 80;}
    @Override public MetadataTypeDescriptor descriptor(){return new MetadataTypeDescriptor(resourceType(),resourceType(),Set.of("APP"),1,contractVersion(),
            MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);}
    @Override public void authorize(ReleaseAccess access){
        if(access.actor().type()!=PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("iam:tenant-initialization:write")) throw invalid();
    }
    @Override public PortableArtifact export(ReleaseAccess access,ExportRequest request){return exporter.export(access,request);}
    @Override public PortableArtifact exportDependency(ReleaseAccess access,ArtifactRef source){return exporter.exportDependency(access,source);}
    @Override public ValidationReport validate(InstallScope scope,MetadataValidationInput input){
        try{
            authorize(scope.access());if(!input.dependencies().isEmpty()) throw invalid();
            var content=read(scope.access(),input.artifact());requireBindings(scope.access(),content,input.artifact(),input.bindings());
            service.validateDefinition(scope.access().securityContext(),new NativeMetadataOwner(MetadataScope.APP,scope.access().appId(),null),
                    content.toDefinition(ArtifactBindingKeys.values(input.artifact(),input.bindings(),content.bindingSlots().keySet())));
            return valid(content);
        }catch(RuntimeException failure){return rejected(input.artifact().ref());}
    }
    @Override public PreparedArtifact prepare(InstallScope scope,InstallInput input){
        OwnedPreparationEvidence.requireScope(scope,input);var report=validate(scope,input.nativeValidationInput());
        if(report.valid()) try{nativePrepared(scope.access(),input.material());}catch(RuntimeException failure){report=rejected(input.material().artifact().ref());}
        return OwnedPreparationEvidence.checkedPortable(scope,input,report,contractVersion(),clock);
    }
    @Override public ValidationReport verify(InstallScope scope,PreparedArtifact prepared){
        OwnedPreparationEvidence.requireScope(scope,new InstallInput(prepared.material(),Optional.of(prepared)));
        if(prepared.mode()!=descriptor().preparationMode() || prepared.candidate()!=null) throw invalid();
        return validate(scope,new InstallInput(prepared.material(),Optional.of(prepared)).nativeValidationInput());
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = projection(plan.expectedHead());
        return RuntimeImpact.known(RuntimeImpact.enabled(active(before.root()), true),
                new RuntimeImpact.Effect(RuntimeImpact.Field.ACTIVE_INITIALIZATION_TEMPLATE, selected(before), new RuntimeImpact.TextValue(plan.key().resourceCode())));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var before = projection(plan.expectedCurrent()); var proposed = projection(plan.restoreTarget());
        return RuntimeImpact.known(RuntimeImpact.enabled(active(before.root()), active(proposed.root())),
                new RuntimeImpact.Effect(RuntimeImpact.Field.ACTIVE_INITIALIZATION_TEMPLATE, selected(before), selected(proposed)));
    }
    private static boolean active(IamInitializationInstallationService.Root root) {
        return root != null && root.status() == IamTenantAppInitializationTemplateStatus.ACTIVE && root.selectedVersionId() != null;
    }
    private static RuntimeImpact.Value selected(Projection projection) {
        var selected = active(projection.root()) ? projection.root() : active(projection.otherActive()) ? projection.otherActive() : null;
        return selected == null ? new RuntimeImpact.AbsentValue() : new RuntimeImpact.TextValue(selected.code());
    }

    @Override public ItemPlan preview(ReleaseAccess access,Long installationId,PreparedArtifact prepared,Map<ArtifactRef,ItemPlan> preceding){
        authorize(access);requireInstallation(installationId,prepared.reference());var actual=nativePrepared(access,prepared.material());
        var state=service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode());var expected=head(key(prepared),state);
        try{
            if(prepared.state(clock.instant())!=PreparationState.READY || !verify(new InstallScope(access,installationId,prepared.material().planRevision()),prepared).valid()) throw invalid();
            var action=state.otherActive()!=null || state.root()!=null && state.root().activeVersionId()!=null?Action.REPLACE:Action.PUBLISH;
            return new ItemPlan(prepared.reference(),List.of(),expected,action,service.contentDigest(actual.content()),prepared.material().dependenciesDigest(),
                    prepared.material().bindingDigest(),List.of(),null,List.of());
        }catch(RuntimeException failure){return blocked(prepared,expected,failure);}
    }
    @Override public void revalidate(ReleaseAccess access,Long installationId,ItemPlan plan){
        authorize(access);requireInstallation(installationId,plan.preparation());var prepared=prepared(access,plan.preparation());
        if(prepared.state(clock.instant())!=PreparationState.READY || !verify(new InstallScope(access,installationId,plan.preparation().planRevision()),prepared).valid()
                || !plan.semanticDigest().equals(service.contentDigest(nativePrepared(access,prepared.material()).content()))
                || !plan.bindingDigest().equals(prepared.material().bindingDigest()) || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access,ItemPlan plan){
        var actual=nativePrepared(access,prepared(access,plan.preparation()).material());return head(plan.key(),service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode()));
    }
    @Override public TargetHead lockHead(ReleaseAccess access,ItemPlan plan){return head(plan.key(),service.lock(access.securityContext(),nativePrepared(access,prepared(access,plan.preparation()).material())));}
    @Override public AppliedItem apply(ReleaseAccess access,Long installationId,ItemPlan plan,TargetHead observed,Map<ArtifactRef,NativeVersion> dependencies){
        revalidate(access,installationId,plan);unchanged(inspectHead(access,plan),observed);
        if(plan.action()!=Action.PUBLISH && plan.action()!=Action.REPLACE) throw invalid();
        var actual=nativePrepared(access,prepared(access,plan.preparation()).material());
        var published=service.publish(access.securityContext(),actual,service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode()));
        return new AppliedItem(plan,version(access,plan.preparation(),published.version().versionId()),observed,head(plan.key(),published.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access,ApplicationView view){
        List<ValidationIssue> issues=new ArrayList<>();var plans=view.operation()==Operation.REVERT
                ?view.reverts().values().stream().map(value->value.applied().plan()).toList():List.copyOf(view.plans().values());
        for(var plan:plans.stream().filter(value->resourceType().equals(value.key().resourceType())).toList()) try{
            var actual=nativePrepared(access,prepared(access,plan.preparation()).material());var state=service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode());
            if(!head(plan.key(),state).equals(view.heads().get(plan.key()))) throw invalid();
            if(view.operation()==Operation.REVERT){if(!service.projection(state).equals(projection(view.reverts().get(plan.source()).restoreTarget()))) throw invalid();}
            else if(state.root()==null || state.root().status()!=IamTenantAppInitializationTemplateStatus.ACTIVE
                    || !Objects.equals(state.root().activeVersionId(),view.nativeVersions().get(plan.source()).versionId())
                    || !service.export(access.securityContext(),actual.owner(),actual.content().templateCode(),state.root().activeVersionId()).content().equals(actual.content())) throw invalid();
        }catch(RuntimeException failure){issues.add(new ValidationIssue("IAM_INITIALIZATION_FINAL_STATE_INVALID",plan.key().resourceCode(),"$.resources"));}
        return new ValidationReport(issues,json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access,AppliedItem applied,TargetHead receipt,Map<ArtifactRef,RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems){
        unchanged(inspectHead(access,applied.plan()),receipt);var actual=nativePrepared(access,prepared(access,applied.plan().preparation()).material());
        var desired=projection(applied.before());var state=service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode());
        var target=new ExistingHead(applied.plan().key(),state.root().templateId(),((ExistingHead)receipt).rowRevision(),json.canonicalJson(desired),json.digestValue(desired));
        List<ValidationIssue> findings=new ArrayList<>();try{service.validateRestoration(access.securityContext(),actual,applied.nativeVersion().versionId(),state,desired);}
        catch(RuntimeException failure){findings.add(new ValidationIssue("IAM_INITIALIZATION_RESTORATION_UNAVAILABLE",applied.plan().key().resourceCode(),"$.restore"));}
        return new RevertItemPlan(applied,receipt,target,List.of(),desired.root()==null,json.digestValue(List.of(applied.nativeVersion(),desired)),findings);
    }
    @Override public void revalidateRevert(ReleaseAccess access,Long installationId,RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans){
        authorize(access);requireInstallation(installationId,plan.applied().plan().preparation());unchanged(inspectHead(access,plan.applied().plan()),plan.expectedCurrent());
        var actual=nativePrepared(access,prepared(access,plan.applied().plan().preparation()).material());var desired=projection(plan.restoreTarget());
        if(!plan.findings().isEmpty() || !desired.equals(projection(plan.applied().before()))
                || !json.digestValue(List.of(plan.applied().nativeVersion(),desired)).equals(plan.restorationDigest())) throw invalid();
        service.validateRestoration(access.securityContext(),actual,plan.applied().nativeVersion().versionId(),service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode()),desired);
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access,RevertItemPlan plan){return lockHead(access,plan.applied().plan());}
    @Override public AppliedItem revert(ReleaseAccess access,Long installationId,RevertItemPlan plan,TargetHead observed,Map<ArtifactRef,NativeVersion> dependencies){
        revalidateRevert(access,installationId,plan, java.util.Map.of());unchanged(inspectHead(access,plan.applied().plan()),observed);
        var actual=nativePrepared(access,prepared(access,plan.applied().plan().preparation()).material());
        var after=service.restore(access.securityContext(),actual,plan.applied().nativeVersion().versionId(),service.inspect(access.securityContext(),actual.owner(),actual.content().templateCode()),projection(plan.restoreTarget()));
        return new AppliedItem(plan.applied().plan(),version(access,plan.applied().plan().preparation(),plan.applied().nativeVersion().versionId()),observed,head(plan.key(),after));
    }
    private Prepared nativePrepared(ReleaseAccess access,InstallationMaterial material){
        var content=read(access,material.artifact());
        if(!material.owner().equals(new NativeMetadataOwner(MetadataScope.APP,access.appId(),null)) || !material.files().isEmpty() || !material.dependencies().isEmpty()) throw invalid();
        requireBindings(access,content,material.artifact(),material.bindings());
        return service.prepare(access.securityContext(),material.owner(),material.nativeReference(),
                content.toDefinition(ArtifactBindingKeys.values(material.artifact(),material.bindings(),content.bindingSlots().keySet())));
    }
    private void requireBindings(ReleaseAccess access,IamInitializationPortableContent content,PortableArtifact artifact,Map<String,BindingSnapshot> snapshots){
        var slots=content.bindingSlots().entrySet().stream().collect(Collectors.toMap(
                entry -> ArtifactBindingKeys.logicalKey(artifact.ref(),entry.getKey()), Map.Entry::getValue));
        if(!slots.keySet().equals(snapshots.keySet()) || artifact.environmentRequirements().size()!=slots.size()
                || !slots.keySet().equals(artifact.environmentRequirements().stream().map(value->value.logicalKey()).collect(Collectors.toSet()))) throw invalid();
        var scope=new BindingScope(access,new NativeMetadataOwner(MetadataScope.APP,access.appId(),null),"metadata-release:binding:read");
        for(var requirement:artifact.environmentRequirements()){
            var snapshot=snapshots.get(requirement.logicalKey());
            if(!requirement.kind().equals(slots.get(requirement.logicalKey()).name()) || snapshot.value().kind()!=slots.get(requirement.logicalKey())
                    || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw invalid();
            if(snapshot.value().kind()==BindingValue.Kind.PERMISSION){
                if(!permissions.resolve(scope,requirement,snapshot.value()).equals(snapshot.target())) throw invalid();
            }else if(!TransactionSynchronizationManager.isActualTransactionActive() && !bindings.revalidate(scope,requirement,snapshot.target()).valid()) throw invalid();
        }
    }
    private IamInitializationPortableContent read(ReleaseAccess access,PortableArtifact artifact){
        var source=artifact.ref();var key=source.key();
        if(!resourceType().equals(key.resourceType()) || !"APP".equals(key.metadataScope()) || !access.appCode().equals(key.appCode()) || key.tenantCode()!=null
                || artifact.schemaVersion()!=1 || !artifact.dependencies().isEmpty() || !artifact.capabilities().isEmpty() || !artifact.attachments().isEmpty()
                || !json.artifactDigest(key,source.originDomain(),source.version(),1,artifact.payloadJson(),artifact.dependencies(),artifact.environmentRequirements(),artifact.capabilities(),artifact.attachments()).equals(source.portableDigest())) throw invalid();
        var content=IamInitializationPortableContent.decode(artifact.payloadJson());if(!key.resourceCode().equals(content.templateCode())) throw invalid();return content;
    }
    private PreparedArtifact prepared(ReleaseAccess access,PreparedArtifact.Reference reference){
        var scope=new InstallationMaterialRepository.Scope(access.appId(),access.operationTenantId(),reference.installationId(),reference.planRevision());
        var result=materials.prepared(scope,reference.materialId()).orElseThrow(IamInitializationMetadataContributor::invalid);if(!result.reference().equals(reference)) throw invalid();return result;
    }
    private NativeVersion version(ReleaseAccess access,PreparedArtifact.Reference reference,Long id){
        var material=prepared(access,reference).material();var source=service.export(access.securityContext(),material.owner(),reference.source().key().resourceCode(),id);
        return new NativeVersion(reference.source(),key(reference),source.version().templateId(),id,new NativeMetadataRevision.StateDigest(IamInitializationInstallationService.digest(source.version())),
                service.contentDigest(source.content()),material.dependenciesDigest(),material.bindingDigest());
    }
    private TargetHead head(ResourceKey key,State state){
        String projection=json.canonicalJson(service.projection(state));var revision=new NativeMetadataRevision.StateDigest(service.stateDigest(state));
        return state.root()==null?new ScopedAbsentHead(key,revision,projection,json.digest(projection))
                :new ExistingHead(key,state.root().templateId(),revision,projection,json.digest(projection));
    }
    private static Projection projection(TargetHead head){
        if(head instanceof AbsentHead) return new Projection(null,null);
        return IamInitializationInstallationService.decode(head instanceof ExistingHead existing?existing.stateJson():((ScopedAbsentHead)head).stateJson(),Projection.class);
    }
    private ValidationReport valid(Object value){return new ValidationReport(List.of(),json.digestValue(value));}
    private ValidationReport rejected(Object value){return new ValidationReport(List.of(new ValidationIssue("IAM_INITIALIZATION_TARGET_INVALID",resourceType(),"$.payload")),json.digestValue(value));}
    private static void requireInstallation(Long id,PreparedArtifact.Reference reference){if(!id.equals(reference.installationId())) throw invalid();}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("IAM_INITIALIZATION_RELEASE_INVALID");}
}
