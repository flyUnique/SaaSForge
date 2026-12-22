package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.application.DocumentTemplateInstallationService.Prepared;
import io.saasforge.document.application.DocumentTemplateInstallationService.Projection;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplatePortableContent;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.State;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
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
import java.util.Set;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.installation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Native immutable candidates, original-context target file/render checks and atomic selection restoration. */
public final class DocumentMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final DocumentTemplateInstallationService service;
    private final DocumentPortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;
    public DocumentMetadataContributor(DocumentTemplateInstallationService service, DocumentPortableArtifactExporter exporter,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter); this.materials = Objects.requireNonNull(materials);
        this.json = Objects.requireNonNull(json); this.mapper = JsonContractSupport.strictCopy(Objects.requireNonNull(mapper)).rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
    }
    @Override public String resourceType() { return "DOCUMENT_TEMPLATE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 70; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return exporter.exportDependency(access, reference); }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("document:template:manage")) throw invalid();
    }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try { authorize(scope.access()); if (!input.dependencies().isEmpty() || !input.bindings().isEmpty()) throw invalid(); return valid(read(scope.access(), input.artifact())); }
        catch (RuntimeException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input); var report = validate(scope, input.nativeValidationInput()); NativeCandidateRef candidate = null;
        if (report.valid()) {
            var material = input.material(); var content = read(scope.access(), material.artifact()); requireOwner(scope.access(), material);
            var file = material.files().get(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY);
            var prepared = service.prepareInstallationContent(scope.access().securityContext(), material.owner(), material.nativeReference(),
                    content.definition(DocumentTemplateSource.fileAsset(file.tenantId(), file.fileCode())), scope.access().requireExecutionFence());
            String digest = service.contentDigest(service.candidateContent(scope.access().securityContext(), prepared));
            candidate = new NativeCandidateRef(material.id(), material.installationId(), material.planRevision(), material.artifact().ref(), material.owner(),
                    material.materialDigest(), prepared.templateId(), prepared.revisionId(), new NativeMetadataRevision.StateDigest(digest), digest);
            report = valid(candidate);
        }
        return OwnedPreparationEvidence.checked(scope, input, candidate, report, contractVersion(), Set.of(GateEvidence.Kind.VALIDATION), clock);
    }
    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        try {
            OwnedPreparationEvidence.requireScope(scope, new InstallInput(prepared.material(), java.util.Optional.of(prepared)));
            if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() == null) throw invalid();
            var actual = nativePrepared(scope.access(), prepared.material()); service.verifyPreparation(scope.access().securityContext(), actual);
            if (!candidateMatches(scope.access(), prepared, actual)) throw invalid(); return valid(prepared.candidate());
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
    private static boolean runtimeEnabled(Projection value) { return value.publishedRevisionId() != null; }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference()); var actual = nativePrepared(access, prepared.material());
        var state = service.inspect(access.securityContext(), actual.owner(), actual.identity()); var expected = head(key(prepared), state);
        try {
            if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            return new ItemPlan(prepared.reference(), List.of(), expected, state.publishedRevisionId() == null ? Action.PUBLISH : Action.REPLACE,
                    prepared.candidate().contentDigest(), prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), List.of(), null, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation()); var prepared = prepared(access, plan.preparation());
        if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()
                || !plan.semanticDigest().equals(prepared.candidate().contentDigest()) || !plan.bindingDigest().equals(prepared.material().bindingDigest())
                || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); var actual = nativePrepared(access, prepared(access, plan.preparation()).material());
        return head(plan.key(), service.inspect(access.securityContext(), actual.owner(), actual.identity()));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidate(access, installationId, plan); if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var actual = nativePrepared(access, prepared(access, plan.preparation()).material()); var before = service.inspect(access.securityContext(), actual.owner(), actual.identity());
        unchanged(head(plan.key(), before), observed); var applied = service.finalizeInstallationPublication(access.securityContext(), actual, before);
        return new AppliedItem(plan, version(access, plan.preparation()), observed, head(plan.key(), applied.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        var issues = new ArrayList<ValidationIssue>();
        for (var actual : view.nativeVersions().values().stream().filter(value -> resourceType().equals(value.key().resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(actual.source()) : view.reverts().get(actual.source()).applied().plan();
            try {
                if (!version(access, plan.preparation()).equals(actual) || !plan.semanticDigest().equals(actual.contentDigest())) throw invalid();
                unchanged(inspectHead(access, plan), view.heads().get(plan.key())); var selected = projection(view.heads().get(plan.key()));
                if (view.operation() == Operation.APPLY && !actual.versionId().equals(selected.publishedRevisionId())) throw invalid();
                if (view.operation() == Operation.REVERT && !selected.equals(projection(view.reverts().get(actual.source()).restoreTarget()))) throw invalid();
            } catch (RuntimeException failure) { issues.add(new ValidationIssue("DOCUMENT_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(issues, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); var current = inspectHead(access, applied.plan()); unchanged(current, receiptFinalHead);
        var actual = nativePrepared(access, prepared(access, applied.plan().preparation()).material()); service.prepareRestoration(access.securityContext(), actual, access.requireExecutionFence());
        var desired = projection(applied.before()); var observed = (ExistingHead) current; String encoded = json.canonicalJson(desired);
        var target = new ExistingHead(applied.plan().key(), observed.resourceId(), observed.rowRevision(), encoded, json.digest(encoded));
        return new RevertItemPlan(applied, current, target, List.of(), desired.publishedRevisionId() == null, json.digestValue(List.of(applied.nativeVersion(), desired)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation()); unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        service.describeRestoration(access.securityContext(), nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material()));
        if (!projection(plan.restoreTarget()).equals(projection(plan.applied().before()))) throw invalid();
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidateRevert(access, installationId, plan, java.util.Map.of());  var item = plan.applied().plan();
        var actual = nativePrepared(access, prepared(access, item.preparation()).material()); unchanged(inspectHead(access, item), observed);
        service.restore(access.securityContext(), service.describeRestoration(access.securityContext(), actual));
        return new AppliedItem(item, version(access, item.preparation()), observed, inspectHead(access, item));
    }
    private DocumentTemplatePortableContent read(ReleaseAccess access, PortableArtifact artifact) {
        var key = artifact.ref().key();
        if (!resourceType().equals(key.resourceType()) || !"APP".equals(key.metadataScope()) || !access.appCode().equals(key.appCode()) || key.tenantCode() != null
                || artifact.schemaVersion() != 1 || !artifact.dependencies().isEmpty() || !artifact.environmentRequirements().isEmpty() || artifact.attachments().size() != 1
                || !json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), 1, artifact.payloadJson(), artifact.dependencies(),
                artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        try {
            var content = mapper.readValue(artifact.payloadJson(), DocumentTemplatePortableContent.class); var file = artifact.attachments().getFirst();
            if (!content.identity().resourceCode().equals(key.resourceCode()) || !artifact.capabilities().equals(List.of(DocumentPortableArtifactExporter.renderer(content.templateType())))
                    || !DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY.equals(file.logicalKey()) || !DocumentInstallationFileAdapter.SOURCE_PURPOSE.equals(file.purpose())
                    || !content.contentType().equals(file.contentType()) || !content.checksumSha256().equals(file.checksumSha256()) || file.sizeBytes() > DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES) throw invalid();
            return content;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        authorize(access); requireOwner(access, material); var portable = read(access, material.artifact());
        var actual = service.describePreparation(access.securityContext(), material.owner(), material.nativeReference(), portable.identity());
        var content = service.candidateContent(access.securityContext(), actual); var file = material.files().get(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY);
        if (!portable.equals(DocumentTemplatePortableContent.from(content))
                || !content.template().source().equals(DocumentTemplateSource.fileAsset(file.tenantId(), file.fileCode()))) throw invalid(); return actual;
    }
    private boolean candidateMatches(ReleaseAccess access, PreparedArtifact prepared, Prepared actual) {
        String digest = service.contentDigest(service.candidateContent(access.securityContext(), actual)); var candidate = prepared.candidate();
        return candidate.resourceId().equals(actual.templateId()) && candidate.versionId().equals(actual.revisionId())
                && candidate.contentDigest().equals(digest) && candidate.revision().equals(new NativeMetadataRevision.StateDigest(digest));
    }
    private void requireOwner(ReleaseAccess access, InstallationMaterial material) {
        if (!material.owner().equals(new NativeMetadataOwner(MetadataScope.APP, access.appId(), null)) || !material.bindings().isEmpty() || !material.dependencies().isEmpty()
                || !material.files().keySet().equals(Set.of(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY))) throw invalid();
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var actual = materials.prepared(scope, reference.materialId()).orElseThrow(DocumentMetadataContributor::invalid);
        if (!actual.reference().equals(reference)) throw invalid(); return actual;
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var material = prepared(access, reference).material(); var actual = nativePrepared(access, material);
        var source = service.describePublication(access.securityContext(), actual.owner(), actual.identity(), actual.revisionId());
        return new NativeVersion(reference.source(), key(reference), actual.templateId(), actual.revisionId(), new NativeMetadataRevision.StateDigest(source.revision().digest()),
                source.revision().digest(), material.dependenciesDigest(), material.bindingDigest());
    }
    private TargetHead head(ResourceKey key, State state) {
        if (state.templateId() == null) throw invalid(); String projection = json.canonicalJson(new Projection(state.publishedRevisionId()));
        return new ExistingHead(key, state.templateId(), new NativeMetadataRevision.StateDigest(service.stateDigest(state)), projection, json.digest(projection));
    }
    private Projection projection(TargetHead head) {
        if (!(head instanceof ExistingHead actual)) throw invalid();
        try { return mapper.readValue(actual.stateJson(), Projection.class); } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private ValidationReport valid(Object proof) { return new ValidationReport(List.of(), json.digestValue(proof)); }
    private ValidationReport rejected(Object proof) { return new ValidationReport(List.of(new ValidationIssue("DOCUMENT_TARGET_VALIDATION_FAILED", resourceType(), "$.payload")), json.digestValue(proof)); }
    private static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!id.equals(reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("DOCUMENT_RELEASE_INVALID"); }
}
