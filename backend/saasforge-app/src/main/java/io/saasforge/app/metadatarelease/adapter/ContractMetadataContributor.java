package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.contract.application.ContractInstallationPreviewInputs;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractInstallationPublicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplatePortableContent;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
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
import java.util.Set;
import java.util.stream.Collectors;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Complete target definitions and genuine native worker evidence; finalizers perform only fenced database work. */
public final class ContractMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private record Target(DocumentTemplateInstallationService.Prepared document, ContractTemplateDefinition definition) { }
    private final ContractTemplateInstallationService contracts;
    private final ContractInstallationPublicationService publications;
    private final ContractInstallationPreviewSubmissionService previews;
    private final ContractTemplateValidationService validation;
    private final ContractInstallationPreviewRepository requests;
    private final ContractInstallationPreviewProofRepository proofs;
    private final DocumentTemplateInstallationService documents;
    private final ContractPortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Map<BindingValue.Kind, io.saasforge.app.metadatarelease.adapter.binding.SigningBindingResolver> signingBindings;
    public ContractMetadataContributor(ContractTemplateInstallationService contracts, ContractInstallationPublicationService publications,
            ContractInstallationPreviewSubmissionService previews, ContractTemplateValidationService validation,
            ContractInstallationPreviewRepository requests, ContractInstallationPreviewProofRepository proofs,
            DocumentTemplateInstallationService documents, ContractPortableArtifactExporter exporter,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock,
            io.saasforge.contract.application.ContractSigningIdentityApplicationService identities) {
        this.contracts=Objects.requireNonNull(contracts); this.publications=Objects.requireNonNull(publications); this.previews=Objects.requireNonNull(previews);
        this.validation=Objects.requireNonNull(validation); this.requests=Objects.requireNonNull(requests); this.proofs=Objects.requireNonNull(proofs);
        this.documents=Objects.requireNonNull(documents); this.exporter=Objects.requireNonNull(exporter); this.materials=Objects.requireNonNull(materials);
        this.json=Objects.requireNonNull(json); this.mapper=JsonContractSupport.strictCopy(mapper).rebuild().findAndAddModules()
                .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build(); this.clock=Objects.requireNonNull(clock);
        this.signingBindings=Map.of(
                BindingValue.Kind.SIGNING_ENTITY,new io.saasforge.app.metadatarelease.adapter.binding.SigningBindingResolver(BindingValue.Kind.SIGNING_ENTITY,identities,clock),
                BindingValue.Kind.SIGNING_SIGNER,new io.saasforge.app.metadatarelease.adapter.binding.SigningBindingResolver(BindingValue.Kind.SIGNING_SIGNER,identities,clock),
                BindingValue.Kind.SIGNING_SEAL,new io.saasforge.app.metadatarelease.adapter.binding.SigningBindingResolver(BindingValue.Kind.SIGNING_SEAL,identities,clock));
    }
    @Override public String resourceType() { return "CONTRACT_TEMPLATE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 75; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(),resourceType(),Set.of("APP"),1,contractVersion(),
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type()!=PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("contract:template:manage")) throw invalid();
    }
    @Override public PortableArtifact export(ReleaseAccess access,ExportRequest request) { return exporter.export(access,request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access,ArtifactRef source) { return exporter.exportDependency(access,source); }
    @Override public ValidationReport validate(InstallScope scope,MetadataValidationInput input) {
        try {
            authorize(scope.access()); var content=read(scope.access(),input.artifact()); requireBindings(scope.access(),content,input.artifact(),input.bindings());
            if (!input.dependencies().keySet().equals(Set.of(content.document().reference()))) throw invalid();
            requireDocument(scope.access(), input.artifact(), content, input.dependencies().get(content.document().reference()).preparation());
            return valid(content);
        } catch (RuntimeException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope,InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope,input); var report=validate(scope,input.nativeValidationInput()); NativeCandidateRef candidate=null;
        ContractTemplateInstallationService.Prepared actual=null;
        if (report.valid()) {
            var target=target(scope.access(),input.material());
            actual=contracts.prepare(scope.access().securityContext(),input.material().owner(),input.material().nativeReference(),target.definition(),target.document(),scope.access().requireExecutionFence());
            var nativeCandidate=contracts.candidate(scope.access().securityContext(),actual);
            String digest=contracts.contentDigest(nativeCandidate.definition());
            candidate=new NativeCandidateRef(input.material().id(),input.material().installationId(),input.material().planRevision(),input.material().artifact().ref(),
                    input.material().owner(),input.material().materialDigest(),nativeCandidate.version().templateId(),actual.versionId(),new NativeMetadataRevision.StateDigest(digest),digest);
            report=validation.validatePrepared(nativeCandidate.version(),documents.candidateContent(scope.access().securityContext(),target.document())).valid()
                    ? valid(candidate) : rejected(candidate);
        }
        var checked=OwnedPreparationEvidence.checked(scope,input,candidate,report,contractVersion(),Set.of(GateEvidence.Kind.VALIDATION,GateEvidence.Kind.PREVIEW),clock);
        if (!report.valid()) return checked;
        var submitted=previews.submit(scope.access().securityContext(),actual,scope.access().requireExecutionFence());
        var successful=proofs.successful(scope.access().appId(),submitted.requestId(),clock.instant());
        if (successful.isEmpty()) return checked;
        var proof=successful.orElseThrow(); var evidence=new ArrayList<>(checked.evidence());
        evidence.removeIf(value->value.kind()==GateEvidence.Kind.PREVIEW && value.subject().equals(checked.subject()));
        evidence.add(new GateEvidence(proof.id(),GateEvidence.Kind.PREVIEW,checked.subject(),GateEvidence.Outcome.PASSED,contractVersion(),
                new ReleaseActor(PrincipalType.SYSTEM,null,"async_job:"+proof.jobId()),proof.validatedAt(),proof.expiresAt(),json.digestValue(proof)));
        return new PreparedArtifact(checked.material(),checked.mode(),candidate,checked.requiredGates(),evidence,report);
    }
    @Override public ValidationReport verify(InstallScope scope,PreparedArtifact prepared) {
        try {
            OwnedPreparationEvidence.requireScope(scope,new InstallInput(prepared.material(),java.util.Optional.of(prepared)));
            if (!validate(scope, new InstallInput(prepared.material(),java.util.Optional.of(prepared)).nativeValidationInput()).valid()) throw invalid();
            var actual=nativePrepared(scope.access(),prepared.material()); contracts.verifyPreparation(scope.access().securityContext(),actual);
            var nativeCandidate=contracts.candidate(scope.access().securityContext(),actual); var digest=contracts.contentDigest(nativeCandidate.definition());
            if (prepared.candidate()==null || !prepared.candidate().versionId().equals(actual.versionId())
                    || !prepared.candidate().resourceId().equals(nativeCandidate.version().templateId()) || !prepared.candidate().contentDigest().equals(digest)
                    || !prepared.candidate().revision().equals(new NativeMetadataRevision.StateDigest(digest))) throw invalid();
            if (prepared.state(clock.instant())==PreparationState.READY) {
                var proof=requireProof(scope.access(),actual,ContractInstallationPreviewRepository.Purpose.INSTALL);
                if (prepared.evidence().stream().noneMatch(value->value.kind()==GateEvidence.Kind.PREVIEW && value.id().equals(proof.id())
                        && value.evidenceDigest().equals(json.digestValue(proof)) && value.currentFor(prepared.subject(),clock.instant()))) throw invalid();
            }
            return valid(prepared.candidate());
        } catch (RuntimeException failure) { return rejected(prepared.material().artifact().ref()); }
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = projection(plan.expectedHead());
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(before), plan.action().preservesHead() ? runtimeEnabled(before) : true));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(projection(plan.expectedCurrent())), runtimeEnabled(projection(plan.restoreTarget()))));
    }
    private static boolean runtimeEnabled(ContractTemplateInstallationService.Projection value) { return value.publishedVersionId() != null && value.status() == io.saasforge.contract.domain.ContractTemplateStatus.ACTIVE; }

    @Override public ItemPlan preview(ReleaseAccess access,Long installationId,PreparedArtifact prepared,Map<ArtifactRef,ItemPlan> preceding) {
        authorize(access); var actual=nativePrepared(access,prepared.material()); var expected=head(key(prepared),contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode()));
        try {
            requireInstallation(installationId,prepared.reference());
            if (prepared.state(clock.instant())!=PreparationState.READY || !verify(new InstallScope(access,installationId,prepared.material().planRevision()),prepared).valid()) throw invalid();
            return new ItemPlan(prepared.reference(),List.copyOf(prepared.material().dependencies().values()),expected,
                    contracts.projection(contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode())).publishedVersionId()==null?Action.PUBLISH:Action.REPLACE,
                    prepared.candidate().contentDigest(),prepared.material().dependenciesDigest(),prepared.material().bindingDigest(),List.of(),null,List.of());
        } catch (RuntimeException failure) { return blocked(prepared,expected,failure); }
    }
    @Override public void revalidate(ReleaseAccess access,Long installationId,ItemPlan plan) {
        requireInstallation(installationId,plan.preparation()); var prepared=prepared(access,plan.preparation());
        if (prepared.state(clock.instant())!=PreparationState.READY || !verify(new InstallScope(access,installationId,plan.preparation().planRevision()),prepared).valid()
                || !plan.semanticDigest().equals(prepared.candidate().contentDigest()) || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest())
                || !plan.bindingDigest().equals(prepared.material().bindingDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access,ItemPlan plan) {
        var actual=nativePreparedIdentity(access,prepared(access,plan.preparation()).material()); return head(plan.key(),contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode()));
    }
    @Override public TargetHead lockHead(ReleaseAccess access,ItemPlan plan) {
        var actual=nativePrepared(access,prepared(access,plan.preparation()).material()); return head(plan.key(),contracts.lock(access.securityContext(),actual));
    }
    @Override public AppliedItem apply(ReleaseAccess access,Long installationId,ItemPlan plan,TargetHead observed,Map<ArtifactRef,NativeVersion> dependencies) {
        revalidate(access,installationId,plan); unchanged(inspectHead(access,plan),observed);
        if (plan.action()!=Action.PUBLISH && plan.action()!=Action.REPLACE) throw invalid();
        var material=prepared(access,plan.preparation()).material(); var actual=nativePrepared(access,material); var target=target(access,material);
        var source=read(access,material.artifact()).document().reference(); var dependency=dependencies.get(source);
        if (dependencies.size()!=1 || dependency==null || !dependency.resourceId().equals(target.document().templateId())
                || !Objects.equals(dependency.versionId(),target.document().revisionId())) throw invalid();
        var proof=requireProof(access,actual,ContractInstallationPreviewRepository.Purpose.INSTALL);
        publications.finalizeInstallationPublication(access.securityContext(),actual,contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode()),proof.requestId());
        return new AppliedItem(plan,version(access,plan.preparation()),observed,inspectHead(access,plan));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access,ApplicationView view) {
        List<ValidationIssue> issues=new ArrayList<>();
        var selectedPlans=view.operation()==Operation.REVERT
                ? view.reverts().values().stream().map(value->value.applied().plan()).toList() : List.copyOf(view.plans().values());
        for (var plan:selectedPlans.stream().filter(value->resourceType().equals(value.key().resourceType())).toList()) {
            try {
                var material=prepared(access,plan.preparation()).material();
                var actual=view.operation()==Operation.REVERT ? nativePreparedIdentity(access,material) : nativePrepared(access,material);
                var state=contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode()); var projection=contracts.projection(state);
                if (!head(plan.key(),state).equals(view.heads().get(plan.key()))) throw invalid();
                if (view.operation()==Operation.REVERT) {
                    if (!projection.equals(projection(view.reverts().get(plan.source()).restoreTarget()))) throw invalid();
                } else if (!Objects.equals(projection.publishedVersionId(),actual.versionId())) throw invalid();
                if (projection.publishedVersionId()!=null) {
                    var selected=contracts.publicationVersion(access.securityContext(),actual.owner(),actual.templateCode(),projection.publishedVersionId());
                    if (selected.status()!=ContractTemplateVersionStatus.PUBLISHED) throw invalid();
                    var doc=documents.describePublicationById(access.securityContext(),actual.owner(),selected.documentTemplateId(),selected.documentRevisionId());
                    if (!validation.validatePrepared(selected,doc.content()).valid()) throw invalid();
                }
            } catch (RuntimeException failure) { issues.add(new ValidationIssue("CONTRACT_FINAL_STATE_INVALID",plan.key().resourceCode(),"$.resources")); }
        }
        return new ValidationReport(issues,json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access,AppliedItem applied,TargetHead receipt,Map<ArtifactRef,RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        unchanged(inspectHead(access,applied.plan()),receipt); var desired=projection(applied.before());
        var target=new ExistingHead(applied.plan().key(),((ExistingHead)receipt).resourceId(),((ExistingHead)receipt).rowRevision(),json.canonicalJson(desired),json.digestValue(desired));
        var actual=nativePrepared(access,prepared(access,applied.plan().preparation()).material()); List<ValidationIssue> findings=new ArrayList<>();
        if (desired.publishedVersionId()!=null) {
            var submitted=previews.submitRestoration(access.securityContext(),actual,access.requireExecutionFence());
            if (proofs.successful(access.appId(),submitted.requestId(),clock.instant()).isEmpty()) findings.add(new ValidationIssue("CONTRACT_RESTORATION_PREVIEW_REQUIRED",applied.plan().key().resourceCode(),"$.preview"));
        }
        var restoredDependencies=restoredDependencies(access,actual,desired);
        return new RevertItemPlan(applied,receipt,target,restoredDependencies,desired.publishedVersionId()==null,
                json.digestValue(List.of(applied.nativeVersion(),desired,restoredDependencies)),findings);
    }
    @Override public void revalidateRevert(ReleaseAccess access,Long installationId,RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId,plan.applied().plan().preparation()); unchanged(inspectHead(access,plan.applied().plan()),plan.expectedCurrent());
        if (!projection(plan.restoreTarget()).equals(projection(plan.applied().before())) || !plan.findings().isEmpty()) throw invalid();
        var actual=nativePrepared(access,prepared(access,plan.applied().plan().preparation()).material());
        var desired=projection(plan.restoreTarget());
        var restoredDependencies=restoredDependencies(access,actual,desired);
        if (!restoredDependencies.equals(plan.restoredDependencies()) || !json.digestValue(List.of(plan.applied().nativeVersion(),desired,restoredDependencies))
                .equals(plan.restorationDigest())) throw invalid();
        if (desired.publishedVersionId()!=null) requireProof(access,actual,ContractInstallationPreviewRepository.Purpose.RESTORE_PUBLISHED);
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access,RevertItemPlan plan) { return lockHead(access,plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access,Long installationId,RevertItemPlan plan,TargetHead observed,Map<ArtifactRef,NativeVersion> dependencies) {
        revalidateRevert(access,installationId,plan, java.util.Map.of()); unchanged(inspectHead(access,plan.applied().plan()),observed);
        var actual=nativePrepared(access,prepared(access,plan.applied().plan().preparation()).material());
        Long request=projection(plan.restoreTarget()).publishedVersionId()==null?null:requireProof(access,actual,ContractInstallationPreviewRepository.Purpose.RESTORE_PUBLISHED).requestId();
        publications.restoreInstallation(access.securityContext(),actual,contracts.inspect(access.securityContext(),actual.owner(),actual.templateCode()),request);
        return new AppliedItem(plan.applied().plan(),version(access,plan.applied().plan().preparation()),observed,inspectHead(access,plan.applied().plan()));
    }
    private List<NativeDependency> restoredDependencies(ReleaseAccess access, ContractTemplateInstallationService.Prepared actual,
            ContractTemplateInstallationService.Projection desired) {
        if (desired.publishedVersionId()==null) return List.of();
        var version=contracts.publicationVersion(access.securityContext(),actual.owner(),actual.templateCode(),desired.publishedVersionId());
        var document=documents.describePublicationById(access.securityContext(),actual.owner(),version.documentTemplateId(),version.documentRevisionId());
        var template=document.content().template();
        var identity=new io.saasforge.document.domain.DocumentTemplateIdentity(template.templateCode(),template.templateVersion());
        return List.of(new NativeDependency(new ResourceKey("DOCUMENT_TEMPLATE",actual.owner(),identity.resourceCode()),
                template.id(),document.revision().id(),new NativeMetadataRevision.StateDigest(document.revision().digest()),document.revision().digest(),false));
    }
    private ContractPortableContent read(ReleaseAccess access,PortableArtifact artifact) {
        var source=artifact.ref(); var key=source.key();
        if (!resourceType().equals(key.resourceType()) || !"APP".equals(key.metadataScope()) || !access.appCode().equals(key.appCode()) || key.tenantCode()!=null
                || artifact.schemaVersion()!=1 || !artifact.attachments().isEmpty() || artifact.payloadJson().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>256*1024
                || !json.artifactDigest(key,source.originDomain(),source.version(),1,artifact.payloadJson(),artifact.dependencies(),artifact.environmentRequirements(),artifact.capabilities(),artifact.attachments()).equals(source.portableDigest())) throw invalid();
        try {
            var content=mapper.readValue(artifact.payloadJson(),ContractPortableContent.class);
            if (!key.resourceCode().equals(content.templateCode()) || !artifact.dependencies().equals(List.of(content.document().reference()))) throw invalid();
            return content;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private void requireBindings(ReleaseAccess access,ContractPortableContent content,PortableArtifact artifact,Map<String,BindingSnapshot> bindings) {
        Map<String, String> slots = new java.util.LinkedHashMap<>();
        content.options().entities().forEach(option -> slots.put(ArtifactBindingKeys.logicalKey(artifact.ref(), option.logicalKey()), "SIGNING_ENTITY"));
        content.options().signers().forEach(option -> slots.put(ArtifactBindingKeys.logicalKey(artifact.ref(), option.logicalKey()), "SIGNING_SIGNER"));
        content.options().seals().forEach(option -> slots.put(ArtifactBindingKeys.logicalKey(artifact.ref(), option.logicalKey()), "SIGNING_SEAL"));
        if (artifact.environmentRequirements().size() != slots.size() || !slots.keySet().equals(bindings.keySet())) throw invalid();
        if (!bindings.keySet().equals(artifact.environmentRequirements().stream().map(value->value.logicalKey()).collect(Collectors.toSet()))) throw invalid();
        for (var requirement:artifact.environmentRequirements()) {
            if (!requirement.kind().equals(slots.get(requirement.logicalKey()))
                    || !bindings.get(requirement.logicalKey()).value().kind().name().equals(requirement.kind())
                    || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw invalid();
            var resolver=signingBindings.get(bindings.get(requirement.logicalKey()).value().kind());
            var bindingScope=new io.saasforge.metadatarelease.core.model.BindingScope(access,
                    new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,access.appId(),null),"metadata-release:binding:read");
            if (!resolver.resolve(bindingScope,requirement,bindings.get(requirement.logicalKey()).value()).equals(bindings.get(requirement.logicalKey()).target())) throw invalid();
            String field = switch (requirement.kind()) {
                case "SIGNING_ENTITY" -> "jurisdiction";
                case "SIGNING_SIGNER" -> "capacity";
                case "SIGNING_SEAL" -> "purpose";
                default -> throw invalid();
            };
            try {
                var node = mapper.readTree(requirement.contractJson());
                if (!node.isObject() || node.size() != 2 || !node.path("schemaVersion").isIntegralNumber()
                        || !node.path("schemaVersion").canConvertToInt() || node.path("schemaVersion").intValue() != 1
                        || !node.path(field).isTextual() || node.path(field).textValue().isBlank()
                        || !node.path(field).textValue().equals(node.path(field).textValue().trim())) throw invalid();
            } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
        }
    }
    private Target target(ReleaseAccess access,InstallationMaterial material) {
        authorize(access); var content=read(access,material.artifact()); requireBindings(access,content,material.artifact(),material.bindings());
        if (!material.owner().scope().equals(MetadataScope.APP) || !Objects.equals(material.owner().appId(),access.appId()) || !material.files().isEmpty()
                || !material.dependencies().keySet().equals(Set.of(content.document().reference()))) throw invalid();
        var doc=requireDocument(access, material.artifact(), content, material.dependencies().get(content.document().reference()));
        var nativeDoc=documents.candidateContent(access.securityContext(),doc);
        var mapping=nativeDoc.mappings().stream().filter(value->value.mappingCode().equals(content.document().mappingCode()) && value.status()==DocumentTemplateMappingStatus.ACTIVE).findFirst().orElseThrow(ContractMetadataContributor::invalid);
        var localSlots=java.util.stream.Stream.of(content.options().entities(),content.options().signers(),content.options().seals())
                .flatMap(List::stream).map(ContractPortableContent.Option::logicalKey).collect(Collectors.toSet());
        var selected=ArtifactBindingKeys.values(material.artifact(),material.bindings(),localSlots);
        return new Target(doc,content.toDefinition(material.owner().appId(),doc.templateId(),doc.revisionId(),mapping.id(),selected));
    }
    private DocumentTemplateInstallationService.Prepared requireDocument(ReleaseAccess access, PortableArtifact artifact,
            ContractPortableContent content, PreparedArtifact.Reference reference) {
        var prepared=prepared(access,reference);
        if (!reference.source().equals(content.document().reference()) || !prepared.material().owner().scope().equals(MetadataScope.APP)
                || !Objects.equals(prepared.material().owner().appId(),access.appId())) throw invalid();
        var portableDoc=readDocument(prepared.material().artifact());
        var doc=documents.describePreparation(access.securityContext(),prepared.material().owner(),prepared.material().nativeReference(),portableDoc.identity());
        var nativeDoc=documents.candidateContent(access.securityContext(),doc);
        if (prepared.candidate()==null || !prepared.candidate().resourceId().equals(doc.templateId())
                || !prepared.candidate().versionId().equals(doc.revisionId())
                || !prepared.candidate().contentDigest().equals(documents.contentDigest(nativeDoc))
                || !portableDoc.equals(DocumentTemplatePortableContent.from(nativeDoc))
                || !artifact.capabilities().equals(List.of(ContractPortableArtifactExporter.previewCapability(portableDoc.templateType().name())))) throw invalid();
        return doc;
    }
    private DocumentTemplatePortableContent readDocument(PortableArtifact artifact) {
        try { return mapper.readValue(artifact.payloadJson(),DocumentTemplatePortableContent.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    /** Resolve the immutable candidate identity without requiring its dependency to remain installed after a qualified restore. */
    private ContractTemplateInstallationService.Prepared nativePreparedIdentity(ReleaseAccess access, InstallationMaterial material) {
        authorize(access);
        var content = read(access, material.artifact());
        if (!material.owner().scope().equals(MetadataScope.APP) || !Objects.equals(material.owner().appId(), access.appId())) throw invalid();
        var actual = contracts.describePreparation(access.securityContext(), material.owner(), material.nativeReference(), content.templateCode());
        var candidate = contracts.candidate(access.securityContext(), actual);
        if (!candidate.reference().equals(material.nativeReference()) || !candidate.definition().templateCode().equals(content.templateCode())) throw invalid();
        return actual;
    }
    private ContractTemplateInstallationService.Prepared nativePrepared(ReleaseAccess access,InstallationMaterial material) {
        var target=target(access,material); var actual=contracts.describePreparation(access.securityContext(),material.owner(),material.nativeReference(),target.definition().templateCode());
        if (!contracts.candidate(access.securityContext(),actual).definition().equals(target.definition())) throw invalid(); return actual;
    }
    private PreparedArtifact prepared(ReleaseAccess access,PreparedArtifact.Reference reference) {
        var scope=new InstallationMaterialRepository.Scope(access.appId(),access.operationTenantId(),reference.installationId(),reference.planRevision());
        var actual=materials.prepared(scope,reference.materialId()).orElseThrow(ContractMetadataContributor::invalid);
        if (!actual.reference().equals(reference)) throw invalid(); return actual;
    }
    private ContractInstallationPreviewProofRepository.Proof requireProof(ReleaseAccess access,ContractTemplateInstallationService.Prepared prepared,ContractInstallationPreviewRepository.Purpose purpose) {
        var target=contracts.previewTarget(access.securityContext(),prepared,purpose); var dependencies=requests.dependenciesDigest(target.definition());
        var input=ContractInstallationPreviewInputs.calculate(access.securityContext(),prepared.versionId(),purpose,target.version().id(),target.publicationActionId(),
                target.baselineDigest(),contracts.contentDigest(target.definition()),dependencies);
        var request=requests.current(access.appId(),prepared.versionId(),input,clock.instant()).orElseThrow(ContractMetadataContributor::invalid);
        contracts.requirePreviewTarget(access.securityContext(),prepared,request);
        return proofs.successful(access.appId(),request.id(),clock.instant()).orElseThrow(ContractMetadataContributor::invalid);
    }
    private NativeVersion version(ReleaseAccess access,PreparedArtifact.Reference reference) {
        var material=prepared(access,reference).material(); var actual=nativePrepared(access,material);
        var version=contracts.publicationVersion(access.securityContext(),actual.owner(),actual.templateCode(),actual.versionId());
        return new NativeVersion(reference.source(),key(reference),version.templateId(),version.id(),new NativeMetadataRevision.Counter(version.rowVersionNo()),
                contracts.contentDigest(contracts.candidate(access.securityContext(),actual).definition()),material.dependenciesDigest(),material.bindingDigest());
    }
    private TargetHead head(ResourceKey key,ContractTemplateInstallationRepository.State state) {
        String encoded=json.canonicalJson(contracts.projection(state));
        return new ExistingHead(key,state.root().id(),new NativeMetadataRevision.StateDigest(contracts.stateDigest(state)),encoded,json.digest(encoded));
    }
    private ContractTemplateInstallationService.Projection projection(TargetHead head) {
        if (!(head instanceof ExistingHead existing)) throw invalid();
        try { return mapper.readValue(existing.stateJson(),ContractTemplateInstallationService.Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private ValidationReport valid(Object value) { return new ValidationReport(List.of(),json.digestValue(value)); }
    private ValidationReport rejected(Object value) { return new ValidationReport(List.of(new ValidationIssue("CONTRACT_TARGET_VALIDATION_FAILED",resourceType(),"$.payload")),json.digestValue(value)); }
    private static void requireInstallation(Long id,PreparedArtifact.Reference reference) { if (!id.equals(reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_RELEASE_INVALID"); }
}
