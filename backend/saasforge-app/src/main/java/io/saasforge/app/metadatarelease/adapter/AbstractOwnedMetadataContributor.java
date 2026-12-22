package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NamespaceHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ScopedAbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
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

/** Shared portable-material application protocol; every native mutation stays in its owning service. */
abstract class AbstractOwnedMetadataContributor<D, S, P, R> implements MetadataContributor, MetadataApplicationContributor {
    protected record Bound<D>(NativeMetadataOwner owner, D definition) { }
    protected record Publication<S>(Long id, S after) { }
    protected record Identity(Long parentId, Long versionId, String revision, String contentDigest) { }
    protected final InstallationMaterialRepository materials;
    protected final PortableArtifactJson json;
    protected final Clock clock;
    protected AbstractOwnedMetadataContributor(InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        this.materials = Objects.requireNonNull(materials); this.json = Objects.requireNonNull(json); this.clock = Objects.requireNonNull(clock);
    }
    protected abstract Bound<D> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots);
    protected abstract P nativePreparation(ReleaseAccess access, InstallationMaterial material, Bound<D> bound);
    protected abstract S inspect(ReleaseAccess access, Bound<D> bound);
    protected abstract S lock(ReleaseAccess access, P prepared);
    protected abstract Publication<S> publish(ReleaseAccess access, P prepared, S expected);
    protected abstract R projection(S state);
    protected abstract boolean absent(R projection);
    protected abstract Long parentId(S state);
    protected boolean usesNamespaceHead() { return false; }
    protected abstract String nativeDigest(S state);
    protected abstract String semanticDigest(D definition);
    protected abstract R beforeProjection(ReleaseAccess access, P prepared, Long installedId);
    protected abstract void validateRestoration(ReleaseAccess access, P prepared, Long installedId, S current, R desired);
    protected void validateRestorationPlan(ReleaseAccess access, P prepared, Long installedId, S current, R desired,
            Map<ArtifactRef, AppliedItem> packageItems) {
        validateRestoration(access, prepared, installedId, current, desired);
    }
    protected String restorationFailureCode(RuntimeException failure) { return resourceType() + "_RESTORATION_UNAVAILABLE"; }
    protected List<NativeDependency> restorationDependencies(ReleaseAccess access, P prepared, R desired) { return List.of(); }
    protected abstract S restore(ReleaseAccess access, P prepared, Long installedId, S current, R desired);
    protected abstract Identity identity(ReleaseAccess access, InstallationMaterial material, Long installedId);

    protected void prepareMaterial(ReleaseAccess access, InstallationMaterial material) { preparation(access, material); }
    protected void requireMaterial(Bound<D> bound, InstallationMaterial material) {
        if (!material.files().isEmpty() || !material.dependencies().isEmpty()) throw invalid();
    }
    protected S lockMaterial(ReleaseAccess access, InstallationMaterial material) { return lock(access, preparation(access, material)); }
    protected Publication<S> publishMaterial(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions) {
        var nativePrepared = preparation(access, material);
        return publish(access, nativePrepared, inspect(access, bound(access, material)));
    }
    protected P restorationPreparation(ReleaseAccess access, InstallationMaterial material, Long installedId) { return preparation(access, material); }
    protected String restorationDigest(ReleaseAccess access, P prepared, Long id, S current, R desired, boolean inspectResources) {
        return json.digestValue(List.of(id, desired));
    }
    protected void verifyPublication(ReleaseAccess access, InstallationMaterial material, NativeVersion installed, Map<ArtifactRef, NativeVersion> versions) { }

    protected RuntimeImpact installedImpact(R before, D proposed) { return RuntimeImpact.unavailable(); }
    protected RuntimeImpact projectedImpact(R before, R proposed) { return RuntimeImpact.unavailable(); }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var material = prepared(access, plan.preparation()).material(); var definition = bound(access, material);
        var state = inspect(access, definition); unchanged(head(plan.key(), state), plan.expectedHead());
        var before = projection(state);
        return plan.action().preservesHead() ? projectedImpact(before, before) : installedImpact(before, definition.definition());
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var material = prepared(access, plan.applied().plan().preparation()).material();
        var state = inspect(access, bound(access, material)); unchanged(head(plan.key(), state), plan.expectedCurrent());
        if (plan.applied().plan().action().preservesHead()) return projectedImpact(projection(state), projection(state));
        var prepared = restorationPreparation(access, material, plan.applied().nativeVersion().versionId());
        return projectedImpact(projection(state), restorationProjection(access, prepared, plan.applied()));
    }

    @Override public String contractVersion() { return "1"; }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try { authorize(scope.access()); return valid(bind(scope.access(), input.artifact(), input.bindings()).definition()); }
        catch (RuntimeException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var report = validate(scope, input.nativeValidationInput());
        if (report.valid()) try { prepareMaterial(scope.access(), input.material()); } catch (RuntimeException failure) { report = rejected(input.material().artifact().ref()); }
        return readiness(scope, input, report);
    }
    protected PreparedArtifact readiness(InstallScope scope, InstallInput input, ValidationReport report) {
        return OwnedPreparationEvidence.checkedPortable(scope, input, report, contractVersion(), clock);
    }
    protected Set<GateEvidence.Kind> requiredGates() { return Set.of(GateEvidence.Kind.VALIDATION); }
    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        OwnedPreparationEvidence.requireScope(scope, new InstallInput(prepared.material(), Optional.of(prepared)));
        if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() != null) throw invalid();
        if (!prepared.requiredGates().containsAll(requiredGates()) || prepared.state(clock.instant()) != PreparationState.READY) return rejected(prepared.reference());
        for (var gate : requiredGates()) {
            var latest = prepared.evidence().stream().filter(proof -> proof.kind() == gate && proof.subject().equals(prepared.subject()))
                    .max(java.util.Comparator.comparing(GateEvidence::issuedAt).thenComparing(GateEvidence::id));
            if (latest.isEmpty() || !latest.get().validatorVersion().equals(contractVersion())) return rejected(prepared.reference());
        }
        return validate(scope, new InstallInput(prepared.material(), Optional.of(prepared)).nativeValidationInput());
    }
    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var bound = bound(access, prepared.material()); var state = inspect(access, bound); var expected = head(key(prepared), state);
        try {
            if (prepared.state(clock.instant()) != PreparationState.READY || !verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            return new ItemPlan(prepared.reference(), MetadataApplicationSupport.dependencies(prepared), expected, absent(projection(state)) ? Action.PUBLISH : Action.REPLACE,
                    semanticDigest(bound.definition()), prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), List.of(), null, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation()); var prepared = prepared(access, plan.preparation());
        if (prepared.state(clock.instant()) != PreparationState.READY || !verify(new InstallScope(access, installationId, plan.preparation().planRevision()), prepared).valid()
                || !plan.semanticDigest().equals(semanticDigest(bound(access, prepared.material()).definition()))
                || !Set.copyOf(plan.dependencies()).equals(Set.copyOf(prepared.material().dependencies().values()))
                || !plan.bindingDigest().equals(prepared.material().bindingDigest()) || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), inspect(access, bound(access, prepared(access, plan.preparation()).material())));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), lockMaterial(access, prepared(access, plan.preparation()).material()));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidate(access, installationId, plan); unchanged(inspectHead(access, plan), observed); unchanged(plan.expectedHead(), observed);
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var material = prepared(access, plan.preparation()).material();
        var published = publishMaterial(access, material, dependencies);
        return new AppliedItem(plan, version(access, plan.preparation(), published.id()), observed, head(plan.key(), published.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        List<ValidationIssue> issues = new ArrayList<>();
        var plans = view.operation() == Operation.REVERT ? view.reverts().values().stream().map(value -> value.applied().plan()).toList() : List.copyOf(view.plans().values());
        for (var plan : plans.stream().filter(value -> resourceType().equals(value.key().resourceType())).toList()) try {
            var state = inspect(access, bound(access, prepared(access, plan.preparation()).material()));
            if (!head(plan.key(), state).equals(view.heads().get(plan.key()))) throw invalid();
            if (view.operation() == Operation.REVERT) {
                if (!projectionState(projection(state)).equals(stateJson(view.reverts().get(plan.source()).restoreTarget()))) throw invalid();
            } else {
                var identity = version(access, plan.preparation(), view.nativeVersions().get(plan.source()).versionId());
                if (!identity.equals(view.nativeVersions().get(plan.source())) || !identity.contentDigest().equals(plan.semanticDigest())) throw invalid();
                verifyPublication(access, prepared(access, plan.preparation()).material(), identity, view.nativeVersions());
            }
        } catch (RuntimeException failure) { issues.add(new ValidationIssue(resourceType() + "_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        return new ValidationReport(issues, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receipt, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); unchanged(inspectHead(access, applied.plan()), receipt);
        var material = prepared(access, applied.plan().preparation()).material(); var nativePrepared = restorationPreparation(access, material, applied.nativeVersion().versionId());
        var desired = restorationProjection(access, nativePrepared, applied); var state = inspect(access, bound(access, material));
        var desiredState = projectionState(desired); var revision = new NativeMetadataRevision.StateDigest(nativeDigest(state));
        TargetHead target = usesNamespaceHead() ? new NamespaceHead(applied.plan().key(), revision, desiredState, json.digest(desiredState)) : parentId(state) == null ? new ScopedAbsentHead(applied.plan().key(), revision, desiredState, json.digest(desiredState))
                : new ExistingHead(applied.plan().key(), parentId(state), revision, desiredState, json.digest(desiredState));
        List<ValidationIssue> findings = new ArrayList<>();
        List<NativeDependency> restoredDependencies = List.of();
        try {
            validateRestorationPlan(access, nativePrepared, applied.nativeVersion().versionId(), state, desired, packageItems);
            restoredDependencies = restorationDependencies(access, nativePrepared, desired);
        }
        catch (RuntimeException failure) { findings.add(new ValidationIssue(restorationFailureCode(failure), applied.plan().key().resourceCode(), "$.restore")); }
        return new RevertItemPlan(applied, receipt, target, restoredDependencies, absent(desired), restorationDigest(access, nativePrepared, applied.nativeVersion().versionId(), state, desired, true), findings);
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation()); unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        var material = prepared(access, plan.applied().plan().preparation()).material(); var nativePrepared = restorationPreparation(access, material, plan.applied().nativeVersion().versionId());
        var desired = restorationProjection(access, nativePrepared, plan.applied());
        if (!plan.findings().isEmpty() || !projectionState(desired).equals(stateJson(plan.restoreTarget()))
                || !restorationDigest(access, nativePrepared, plan.applied().nativeVersion().versionId(), inspect(access, bound(access, material)), desired, false).equals(plan.restorationDigest())) throw invalid();
        var packageItems = packagePlans.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().applied()));
        validateRestorationPlan(access, nativePrepared, plan.applied().nativeVersion().versionId(), inspect(access, bound(access, material)), desired, packageItems);
        if (!restorationDependencies(access, nativePrepared, desired).equals(plan.restoredDependencies())) throw invalid();
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidateRevert(access, installationId, plan, java.util.Map.of()); unchanged(inspectHead(access, plan.applied().plan()), observed);
        var material = prepared(access, plan.applied().plan().preparation()).material(); var nativePrepared = restorationPreparation(access, material, plan.applied().nativeVersion().versionId());
        var after = restore(access, nativePrepared, plan.applied().nativeVersion().versionId(), inspect(access, bound(access, material)), restorationProjection(access, nativePrepared, plan.applied()));
        if (!projectionState(projection(after)).equals(stateJson(plan.restoreTarget()))) throw invalid();
        return new AppliedItem(plan.applied().plan(), version(access, plan.applied().plan().preparation(), plan.applied().nativeVersion().versionId()), observed, head(plan.applied().plan().key(), after));
    }
    protected Bound<D> bindMaterial(ReleaseAccess access, InstallationMaterial material) {
        return bind(access, material.artifact(), material.bindings());
    }
    protected final Bound<D> bound(ReleaseAccess access, InstallationMaterial material) {
        var result = bindMaterial(access, material);
        if (!result.owner().equals(material.owner())) throw invalid(); requireMaterial(result, material); return result;
    }
    protected final P preparation(ReleaseAccess access, InstallationMaterial material) { return nativePreparation(access, material, bound(access, material)); }
    protected final PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var result = materials.prepared(scope, reference.materialId()).orElseThrow(this::invalid); if (!result.reference().equals(reference)) throw invalid(); return result;
    }
    protected final NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long installedId) {
        var material = prepared(access, reference).material(); var identity = identity(access, material, installedId);
        if (!installedId.equals(identity.versionId())) throw invalid();
        return new NativeVersion(reference.source(), key(reference), identity.parentId(), installedId, new NativeMetadataRevision.StateDigest(identity.revision()),
                identity.contentDigest(), material.dependenciesDigest(), material.bindingDigest());
    }
    protected final TargetHead head(ResourceKey key, S state) {
        var projection = projectionState(projection(state)); var revision = new NativeMetadataRevision.StateDigest(nativeDigest(state));
        return usesNamespaceHead() ? new NamespaceHead(key, revision, projection, json.digest(projection)) : parentId(state) == null ? new ScopedAbsentHead(key, revision, projection, json.digest(projection)) : new ExistingHead(key, parentId(state), revision, projection, json.digest(projection));
    }
    protected R restorationProjection(ReleaseAccess access, P nativePrepared, AppliedItem applied) {
        var desired = beforeProjection(access, nativePrepared, applied.nativeVersion().versionId());
        if (!projectionState(desired).equals(stateJson(applied.before()))) throw invalid(); return desired;
    }
    protected final String projectionState(R projection) { return json.canonicalJson(Map.of("projectionDigest", json.digestValue(projection))); }
    protected final String stateJson(TargetHead head) {
        if (head instanceof AbsentHead) throw invalid();
        if (head instanceof NamespaceHead namespace) return namespace.stateJson();
        return head instanceof ExistingHead existing ? existing.stateJson() : ((ScopedAbsentHead) head).stateJson();
    }
    protected final ValidationReport valid(Object value) { return new ValidationReport(List.of(), json.digestValue(value)); }
    protected final ValidationReport rejected(Object value) { return new ValidationReport(List.of(new ValidationIssue(resourceType() + "_TARGET_INVALID", resourceType(), "$.payload")), json.digestValue(value)); }
    protected static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!id.equals(reference.installationId())) throw new IllegalArgumentException("RELEASE_INSTALLATION_MISMATCH"); }
    protected final IllegalArgumentException invalid() { return new IllegalArgumentException(resourceType() + "_RELEASE_INVALID"); }
}
