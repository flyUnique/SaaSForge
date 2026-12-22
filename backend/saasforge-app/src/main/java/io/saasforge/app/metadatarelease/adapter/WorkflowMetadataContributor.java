package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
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
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService.Content;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService.Prepared;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService.Projection;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService.State;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Real native compilation candidates; the application coordinator owns confirmation and atomic graph execution. */
public final class WorkflowMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final WorkflowTemplateInstallationService service;
    private final WorkflowPortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;

    public WorkflowMetadataContributor(WorkflowTemplateInstallationService service, WorkflowPortableArtifactExporter exporter,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter);
        this.materials = Objects.requireNonNull(materials); this.json = Objects.requireNonNull(json);
        this.mapper = JsonContractSupport.strictCopy(Objects.requireNonNull(mapper)).rebuild().findAndAddModules().build();
        this.clock = Objects.requireNonNull(clock);
    }
    @Override public String resourceType() { return "WORKFLOW_TEMPLATE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 60; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return exporter.exportDependency(access, reference); }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("workflow:template:publish")) throw invalid();
    }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            authorize(scope.access());
            if (!input.dependencies().isEmpty()) throw invalid();
            var content = read(scope.access(), input.artifact());
            owner(scope.access(), input.artifact(), input.bindings());
            return valid(content);
        } catch (IllegalArgumentException | IllegalStateException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var report = validate(scope, input.nativeValidationInput());
        NativeCandidateRef candidate = null;
        if (report.valid()) {
            var material = input.material();
            var content = read(scope.access(), material.artifact());
            if (!material.owner().equals(owner(scope.access(), material.artifact(), material.bindings()))) throw invalid();
            var prepared = service.prepare(scope.access().securityContext(), material.owner(), reference(material), content, scope.access().requireExecutionFence());
            var state = service.inspect(scope.access().securityContext(), material.owner(), content.flowCode());
            candidate = new NativeCandidateRef(material.id(), material.installationId(), material.planRevision(), material.artifact().ref(),
                    material.owner(), material.materialDigest(), state.identityId(), prepared.targetId(),
                    new NativeMetadataRevision.Counter(service.preparationCounter(scope.access().securityContext(), prepared)), service.contentDigest(content));
            report = valid(candidate);
        }
        return OwnedPreparationEvidence.checked(scope, input, candidate, report, contractVersion(), Set.of(GateEvidence.Kind.VALIDATION), clock);
    }
    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        OwnedPreparationEvidence.requireScope(scope, new InstallInput(prepared.material(), Optional.of(prepared)));
        try {
            if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() == null) throw invalid();
            var actual = nativePrepared(scope.access(), prepared.material());
            service.validate(scope.access().securityContext(), actual);
            var state = service.inspect(scope.access().securityContext(), actual.owner(), actual.content().flowCode());
            var candidate = prepared.candidate();
            if (!candidate.resourceId().equals(state.identityId()) || !candidate.versionId().equals(actual.targetId())
                    || !candidate.contentDigest().equals(service.contentDigest(actual.content()))
                    || !candidate.revision().equals(new NativeMetadataRevision.Counter(service.preparationCounter(scope.access().securityContext(), actual)))) throw invalid();
            return valid(candidate);
        } catch (IllegalArgumentException | IllegalStateException failure) { return rejected(prepared.material().artifact().ref()); }
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = projection(plan.expectedHead());
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(before), plan.action().preservesHead() ? runtimeEnabled(before) : true));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(projection(plan.expectedCurrent())), runtimeEnabled(projection(plan.restoreTarget()))));
    }
    private static boolean runtimeEnabled(Projection value) { return !value.published().isEmpty(); }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var actual = nativePrepared(access, prepared.material());
        var state = service.inspect(access.securityContext(), actual.owner(), actual.content().flowCode());
        var expected = head(key(prepared), state);
        try {
            if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            return new ItemPlan(prepared.reference(), List.of(), expected, state.projection().published().isEmpty() ? Action.PUBLISH : Action.REPLACE,
                    service.contentDigest(actual.content()), prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), List.of(), null, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation());
        var prepared = prepared(access, plan.preparation());
        if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()
                || !plan.semanticDigest().equals(service.contentDigest(nativePrepared(access, prepared.material()).content()))
                || !plan.bindingDigest().equals(prepared.material().bindingDigest()) || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); var prepared = nativePrepared(access, prepared(access, plan.preparation()).material());
        return head(plan.key(), service.inspect(access.securityContext(), prepared.owner(), prepared.content().flowCode()));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidate(access, installationId, plan);
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var prepared = nativePrepared(access, prepared(access, plan.preparation()).material());
        var before = service.inspect(access.securityContext(), prepared.owner(), prepared.content().flowCode());
        unchanged(head(plan.key(), before), observed);
        var applied = service.publish(access.securityContext(), prepared, before);
        return new AppliedItem(plan, version(access, plan.preparation(), applied.published().id()), observed, head(plan.key(), applied.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        var findings = new ArrayList<ValidationIssue>();
        for (var actual : view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(actual.source()) : view.reverts().get(actual.source()).applied().plan();
            try {
                if (!version(access, plan.preparation(), actual.versionId()).equals(actual) || !plan.semanticDigest().equals(actual.contentDigest())) throw invalid();
                unchanged(inspectHead(access, plan), view.heads().get(plan.key()));
                var projection = projection(view.heads().get(plan.key()));
                if (view.operation() == Operation.APPLY && (projection.published().isEmpty()
                        || !projection.published().getLast().id().equals(actual.versionId()))) throw invalid();
                if (view.operation() == Operation.REVERT && !projection.equals(projection(view.reverts().get(actual.source()).restoreTarget()))) throw invalid();
            } catch (RuntimeException failure) { findings.add(new ValidationIssue("WORKFLOW_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); var current = inspectHead(access, applied.plan()); unchanged(current, receiptFinalHead);
        var prepared = nativePrepared(access, prepared(access, applied.plan().preparation()).material());
        var desired = projection(applied.before());
        service.validateRestoration(access.securityContext(), prepared, applied.nativeVersion().versionId(),
                service.inspect(access.securityContext(), prepared.owner(), prepared.content().flowCode()), desired);
        var actual = (ExistingHead) current; String state = json.canonicalJson(desired);
        var target = new ExistingHead(applied.plan().key(), actual.resourceId(), actual.rowRevision(), state, json.digest(state));
        return new RevertItemPlan(applied, current, target, List.of(), desired.published().isEmpty(), json.digestValue(List.of(applied.nativeVersion(), desired)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        var prepared = nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material());
        service.validateRestoration(access.securityContext(), prepared, plan.applied().nativeVersion().versionId(),
                service.inspect(access.securityContext(), prepared.owner(), prepared.content().flowCode()), projection(plan.restoreTarget()));
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidateRevert(access, installationId, plan, java.util.Map.of());

        var item = plan.applied().plan(); var prepared = nativePrepared(access, prepared(access, item.preparation()).material());
        var current = service.inspect(access.securityContext(), prepared.owner(), prepared.content().flowCode());
        unchanged(head(item.key(), current), observed);
        var after = service.restore(access.securityContext(), prepared, plan.applied().nativeVersion().versionId(), current, projection(plan.restoreTarget()));
        return new AppliedItem(item, version(access, item.preparation(), plan.applied().nativeVersion().versionId()), observed, head(item.key(), after));
    }
    private Content read(ReleaseAccess access, PortableArtifact artifact) {
        var key = artifact.ref().key();
        if (!key.resourceType().equals(resourceType()) || !descriptor().scopes().contains(key.metadataScope()) || !access.appCode().equals(key.appCode())
                || artifact.schemaVersion() != descriptor().portableSchemaVersion() || !artifact.dependencies().isEmpty() || !artifact.attachments().isEmpty()
                || !artifact.environmentRequirements().equals(WorkflowPortableArtifactExporter.requirements(key))
                || !artifact.capabilities().equals(List.of(WorkflowPortableArtifactExporter.graphCapability()))
                || !json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), artifact.schemaVersion(), artifact.payloadJson(),
                        artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        try {
            var content = mapper.readValue(artifact.payloadJson(), Content.class);
            if (!key.resourceCode().equals(content.flowCode())) throw invalid();
            return content;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private NativeMetadataOwner owner(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> bindings) {
        if (artifact.ref().key().metadataScope().equals("APP")) {
            if (!bindings.isEmpty()) throw invalid();
            return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
        }
        var key = InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey();
        if (!bindings.keySet().equals(Set.of(key)) || !(bindings.get(key).value() instanceof BindingValue.Tenant tenant)) throw invalid();
        return new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), tenant.tenantId());
    }
    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        var content = read(access, material.artifact());
        if (!material.owner().equals(owner(access, material.artifact(), material.bindings()))) throw invalid();
        var prepared = service.describePreparation(access.securityContext(), material.owner(), reference(material), content.flowCode());
        if (!service.contentDigest(prepared.content()).equals(service.contentDigest(content))) throw invalid();
        return prepared;
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var actual = materials.prepared(scope, reference.materialId()).orElseThrow(WorkflowMetadataContributor::invalid);
        if (!actual.reference().equals(reference)) throw invalid();
        return actual;
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long versionId) {
        var material = prepared(access, reference).material(); var actual = nativePrepared(access, material);
        var state = service.inspect(access.securityContext(), actual.owner(), actual.content().flowCode());
        var source = service.describePublication(access.securityContext(), actual.owner(), actual.content().flowCode(), versionId);
        if (!actual.targetId().equals(versionId)) throw invalid();
        return new NativeVersion(reference.source(), key(reference), state.identityId(), versionId, new NativeMetadataRevision.Counter(source.rowVersion()),
                service.contentDigest(source.content()), material.dependenciesDigest(), material.bindingDigest());
    }
    private TargetHead head(ResourceKey key, State state) {
        if (state.identityId() == null) throw invalid();
        String projection = json.canonicalJson(state.projection());
        return new ExistingHead(key, state.identityId(), new NativeMetadataRevision.StateDigest(service.stateDigest(state)), projection, json.digest(projection));
    }
    private Projection projection(TargetHead head) {
        if (!(head instanceof ExistingHead existing)) throw invalid();
        try { return mapper.readValue(existing.stateJson(), Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static NativeInstallationReference reference(InstallationMaterial material) {
        return new NativeInstallationReference(material.installationId(), material.planRevision(), material.materialDigest());
    }
    private ValidationReport valid(Object evidence) { return new ValidationReport(List.of(), json.digestValue(evidence)); }
    private ValidationReport rejected(Object evidence) {
        return new ValidationReport(List.of(new ValidationIssue("WORKFLOW_TARGET_VALIDATION_FAILED", resourceType(), "$.payload")), json.digestValue(evidence));
    }
    private static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!Objects.equals(id, reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("WORKFLOW_RELEASE_INVALID"); }
}
