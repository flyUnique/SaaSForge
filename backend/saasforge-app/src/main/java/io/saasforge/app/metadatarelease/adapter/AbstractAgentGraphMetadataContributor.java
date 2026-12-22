package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.port.metadata.AgentActiveVersionReference;
import io.saasforge.agent.port.metadata.AgentPlannedVersionWithdrawal;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Portable graph preparation seals resource admission; only apply may substitute published native IDs. */
abstract class AbstractAgentGraphMetadataContributor<D, S, P, R> extends AbstractOwnedMetadataContributor<D, S, P, R> {
    private final TenantBindingResolver tenants;
    private final Map<BindingValue.Kind, EnvironmentBindingResolver> bindings;

    protected AbstractAgentGraphMetadataContributor(TenantBindingResolver tenants, Collection<EnvironmentBindingResolver> bindings,
            InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        super(materials, json, clock);
        this.tenants = Objects.requireNonNull(tenants);
        this.bindings = bindings.stream().collect(Collectors.toUnmodifiableMap(EnvironmentBindingResolver::kind, Function.identity()));
    }

    /** Only genuine published items from the trusted application receipt can qualify package consumers. */
    protected final List<AgentPlannedVersionWithdrawal> plannedWithdrawals(
            ReleaseAccess access, Map<ArtifactRef, AppliedItem> packageItems) {
        if (packageItems.size() > 1000) throw invalid();
        var result = new ArrayList<AgentPlannedVersionWithdrawal>();
        for (var entry : packageItems.entrySet()) {
            var applied = entry.getValue(); var plan = applied.plan(); var key = plan.key();
            if (!entry.getKey().equals(plan.source())) throw invalid();
            if (!Set.of("AGENT_CAPABILITY", "AGENT_SKILL_RELEASE", "AGENT_RELEASE").contains(key.resourceType()) || plan.action().reusesVersion()) continue;
            var material = prepared(access, plan.preparation()).material(); var version = applied.nativeVersion();
            if (!key.owner().equals(material.owner()) || !version.key().equals(key) || !version.source().equals(entry.getKey())
                    || !(applied.after() instanceof ExistingHead head)
                    || !head.key().equals(key) || !head.resourceId().equals(version.resourceId())
                    || !(head.rowRevision() instanceof NativeMetadataRevision.StateDigest digest)) throw invalid();
            var consumer = new AgentActiveVersionReference(key.resourceType(), key.owner().appId(), key.owner().tenantId(), key.resourceCode(), version.versionId());
            result.add(new AgentPlannedVersionWithdrawal(consumer, material.nativeReference(), digest));
        }
        return List.copyOf(result);
    }

    protected final NativeDependency capabilityDependency(
            AgentCapabilityInstallationService.Source source) {
        var row = source.version(); var owner = new NativeMetadataOwner((row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, row.scope().appId(), row.scope().tenantId());
        var key = new ResourceKey("AGENT_CAPABILITY", owner, row.ref().capabilityCode());
        return new NativeDependency(key, row.capabilityId(), row.id(),
                new NativeMetadataRevision.StateDigest(AgentCapabilityInstallationService.digest(row)), row.contentHash(), false);
    }
    protected final NativeDependency skillDependency(
            AgentSkillInstallationService.Source source) {
        var row = source.release(); var owner = new NativeMetadataOwner((row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, row.scope().appId(), row.scope().tenantId());
        var key = new ResourceKey("AGENT_SKILL_RELEASE", owner, source.root().code());
        return new NativeDependency(key, row.definitionId(), row.id(),
                new NativeMetadataRevision.StateDigest(AgentSkillInstallationService.digest(row)), row.contentHash(), false);
    }

    @Override protected String restorationFailureCode(RuntimeException failure) {
        return "AGENT_NATIVE_RESTORATION_REFERENCED".equals(failure.getMessage())
                ? "AGENT_NATIVE_RESTORATION_REFERENCED" : super.restorationFailureCode(failure);
    }

    @Override public String contractVersion() { return "3"; }

    protected abstract String resourceDigest(ReleaseAccess access, InstallationMaterial material, Bound<D> bound, boolean inspectResources);

    protected final NativeMetadataOwner resolveOwner(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        var key = artifact.ref().key();
        if (!key.resourceType().equals(resourceType()) || !Set.of("APP", "TENANT").contains(key.metadataScope())
                || !key.appCode().equals(access.appCode()) || artifact.schemaVersion() != 1 || !artifact.capabilities().isEmpty()
                || !json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), artifact.schemaVersion(), artifact.payloadJson(),
                        artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        if (key.metadataScope().equals("APP")) return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
        var requirement = InstallationOwnerResolver.tenantRequirement(key);
        var snapshot = snapshots.get(requirement.logicalKey());
        if (snapshot == null || !(snapshot.value() instanceof BindingValue.Tenant selected) || !artifact.environmentRequirements().contains(requirement)
                || !tenants.resolve(new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), "metadata-release:binding:read"), requirement, snapshot.value())
                        .equals(snapshot.target())) throw invalid();
        return new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), selected.tenantId());
    }

    protected final void requireBindings(ReleaseAccess access, NativeMetadataOwner owner, PortableArtifact artifact,
            Map<String, BindingSnapshot> snapshots, Map<String, BindingValue.Kind> localSlots) {
        var slots = localSlots.entrySet().stream().collect(Collectors.toMap(
                entry -> io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(artifact.ref(), entry.getKey()), Map.Entry::getValue));
        if (owner.tenantId() != null) slots.put(InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey(), BindingValue.Kind.TENANT);
        if (!slots.keySet().equals(snapshots.keySet()) || !slots.keySet().equals(artifact.environmentRequirements().stream()
                .map(value -> value.logicalKey()).collect(Collectors.toSet())) || slots.size() != artifact.environmentRequirements().size()) throw invalid();
        for (var requirement : artifact.environmentRequirements()) {
            var snapshot = snapshots.get(requirement.logicalKey());
            if (!requirement.kind().equals(slots.get(requirement.logicalKey()).name()) || snapshot.value().kind() != slots.get(requirement.logicalKey())) throw invalid();
            if (snapshot.value().kind() == BindingValue.Kind.TENANT) continue;
            var resolver = bindings.get(snapshot.value().kind());
            if (resolver == null || !resolver.resolve(new BindingScope(access, owner, "metadata-release:binding:read"), requirement, snapshot.value()).equals(snapshot.target())) throw invalid();
        }
    }

    @Override protected void requireMaterial(Bound<D> bound, InstallationMaterial material) {
        requireMaterialFiles(bound, material);
        for (var reference : material.dependencies().values()) {
            if (!reference.owner().appId().equals(bound.owner().appId())
                    || reference.owner().tenantId() != null && !Objects.equals(reference.owner().tenantId(), bound.owner().tenantId())) throw invalid();
        }
    }

    protected void requireMaterialFiles(Bound<D> bound, InstallationMaterial material) {
        if (!material.files().isEmpty()) throw invalid();
    }

    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        authorize(scope.access());
        var report = validate(scope, input.nativeValidationInput());
        String proof = json.digestValue("AGENT_RESOURCE_ADMISSION_REJECTED");
        if (report.valid()) try { proof = resourceDigest(scope.access(), input.material(), bound(scope.access(), input.material()), true); }
        catch (RuntimeException failure) { report = rejected(input.material().artifact().ref()); }
        return OwnedPreparationEvidence.checkedPortableReadiness(scope, input, report, contractVersion(), proof, clock);
    }

    @Override protected Set<GateEvidence.Kind> requiredGates() { return Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.READINESS); }

    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        var report = super.verify(scope, prepared);
        if (!report.valid()) return report;
        try {
            var evidence = prepared.evidence().stream().filter(value -> value.kind() == GateEvidence.Kind.READINESS && value.subject().equals(prepared.subject()))
                    .max(Comparator.comparing(GateEvidence::issuedAt).thenComparing(GateEvidence::id)).orElseThrow(this::invalid);
            if (!resourceDigest(scope.access(), prepared.material(), bound(scope.access(), prepared.material()), false).equals(evidence.evidenceDigest())) throw invalid();
            return report;
        } catch (RuntimeException failure) { return rejected(prepared.reference()); }
    }

    protected abstract Publication<S> publishAgentMaterial(ReleaseAccess access, InstallationMaterial material,
            Map<ArtifactRef, NativeVersion> versions, Action action);
    protected abstract Optional<Long> matchingVersion(ReleaseAccess access, InstallationMaterial material,
            Map<ArtifactRef, NativeVersion> versions, boolean currentOnly);
    protected abstract S withdrawPinned(ReleaseAccess access, P prepared, Long installedId, S current);
    protected abstract Long selectedVersionId(S state);
    protected abstract void verifyWithdrawn(ReleaseAccess access, InstallationMaterial material, Long installedId);
    protected abstract void requirePublicationState(ReleaseAccess access, InstallationMaterial material, Long installedId, String stateDigest);
    protected abstract void requireWithdrawalState(ReleaseAccess access, InstallationMaterial material, String stateDigest);

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        var reusedDependencies = new LinkedHashMap<ArtifactRef, NativeVersion>();
        boolean allReusable = true;
        for (var reference : prepared.material().dependencies().values()) {
            var dependency = preceding.get(reference.source());
            if (dependency == null || !dependency.preparation().equals(reference) || !dependency.findings().isEmpty()) throw invalid();
            if (dependency.reusedVersion() == null) allReusable = false;
            else reusedDependencies.put(reference.source(), dependency.reusedVersion());
        }
        var baseline = super.preview(access, installationId, prepared, preceding);
        if (!baseline.findings().isEmpty()) return baseline;
        boolean pinned = preceding.values().stream().anyMatch(item -> item.key().equals(baseline.key()));
        var reusable = allReusable ? matchingVersion(access, prepared.material(), reusedDependencies, !pinned) : Optional.<Long>empty();
        var selected = reusable.map(id -> version(access, prepared.reference(), id)).orElse(null);
        var action = pinned ? (selected == null ? Action.PUBLISH_PINNED : Action.REUSE_PINNED)
                : selected == null ? baseline.action() : Action.REUSE;
        return new ItemPlan(baseline.preparation(), baseline.dependencies(), baseline.expectedHead(), action, baseline.semanticDigest(),
                baseline.dependenciesDigest(), baseline.bindingDigest(), List.of(), selected, List.of());
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed,
            Map<ArtifactRef, NativeVersion> versions) {
        revalidate(access, installationId, plan);
        unchanged(inspectHead(access, plan), observed);
        if (!plan.expectedHead().equals(observed)) {
            if (!plan.action().pinned() || !(observed instanceof ExistingHead current)
                    || !(current.rowRevision() instanceof NativeMetadataRevision.StateDigest stateDigest)) throw invalid();
            requireObservedAction(access, installationId, plan.preparation().planRevision(), plan.key(), stateDigest.value(), versions, false);
        }
        var material = prepared(access, plan.preparation()).material();
        if (plan.action().reusesVersion()) {
            var id = matchingVersion(access, material, versions, !plan.action().pinned()).orElseThrow(this::invalid);
            var selected = version(access, plan.preparation(), id);
            if (!selected.equals(plan.reusedVersion())) throw invalid();
            verifyPublication(access, material, selected, versions);
            return new AppliedItem(plan, selected, observed, observed);
        }
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE && plan.action() != Action.PUBLISH_PINNED) throw invalid();
        var published = publishAgentMaterial(access, material, versions, plan.action());
        return new AppliedItem(plan, version(access, plan.preparation(), published.id()), observed, head(plan.key(), published.after()));
    }
    private void requireObservedAction(ReleaseAccess access, Long installationId, long planRevision, ResourceKey key,
            String stateDigest, Map<ArtifactRef, NativeVersion> versions, boolean withdrawal) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), installationId, planRevision);
        for (var entry : versions.entrySet()) {
            var prior = entry.getValue();
            if (!entry.getKey().equals(prior.source()) || !prior.key().equals(key)) continue;
            var material = materials.find(scope, prior.source()).orElseThrow(this::invalid);
            if (!material.owner().equals(key.owner())) throw invalid();
            try {
                var actual = identity(access, material, prior.versionId());
                if (!actual.parentId().equals(prior.resourceId()) || !new NativeMetadataRevision.StateDigest(actual.revision()).equals(prior.revision())) continue;
                if (withdrawal) requireWithdrawalState(access, material, stateDigest);
                else requirePublicationState(access, material, prior.versionId(), stateDigest);
                return;
            } catch (RuntimeException changed) { /* An earlier action cannot qualify a later native state. */ }
        }
        throw invalid();
    }
    private String pinRestorationDigest(AppliedItem applied) {
        return json.digestValue(Map.of("source", applied.plan().preparation(), "nativeVersion", applied.nativeVersion(), "preserveHead", true));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receipt,
            Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        if (!applied.plan().action().preservesHead()) return super.previewRevert(access, applied, receipt, preceding, packageItems);
        authorize(access); unchanged(inspectHead(access, applied.plan()), receipt);
        var findings = new ArrayList<ValidationIssue>();
        if (!applied.plan().action().reusesVersion()) try {
            var material = prepared(access, applied.plan().preparation()).material();
            var ready = restorationPreparation(access, material, applied.nativeVersion().versionId());
            var current = inspect(access, bound(access, material));
            validateRestorationPlan(access, ready, applied.nativeVersion().versionId(), current, projection(current), packageItems);
        } catch (RuntimeException failed) { findings.add(new ValidationIssue(restorationFailureCode(failed), applied.plan().key().resourceCode(), "$.restore")); }
        return new RevertItemPlan(applied, receipt, receipt, List.of(), false, pinRestorationDigest(applied), findings);
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan,
            Map<ArtifactRef, RevertItemPlan> packagePlans) {
        if (!plan.applied().plan().action().preservesHead()) { super.revalidateRevert(access, installationId, plan, packagePlans); return; }
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        if (!plan.findings().isEmpty() || !pinRestorationDigest(plan.applied()).equals(plan.restorationDigest())) throw invalid();
        if (plan.applied().plan().action().reusesVersion()) return;
        var material = prepared(access, plan.applied().plan().preparation()).material();
        var ready = restorationPreparation(access, material, plan.applied().nativeVersion().versionId());
        var current = inspect(access, bound(access, material));
        var items = packagePlans.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, item -> item.getValue().applied()));
        validateRestorationPlan(access, ready, plan.applied().nativeVersion().versionId(), current, projection(current), items);
    }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed,
            Map<ArtifactRef, NativeVersion> versions) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        unchanged(inspectHead(access, plan.applied().plan()), observed);
        if (!plan.expectedCurrent().equals(observed)) {
            if (!(observed instanceof ExistingHead current) || !(current.rowRevision() instanceof NativeMetadataRevision.StateDigest revision)) throw invalid();
            requireObservedAction(access, installationId, plan.applied().plan().preparation().planRevision(), plan.key(), revision.value(), versions, true);
        }
        if (!plan.findings().isEmpty()) throw invalid();
        var applied = plan.applied();
        if (applied.plan().action().reusesVersion()) return new AppliedItem(applied.plan(), applied.nativeVersion(), observed, observed);
        var material = prepared(access, applied.plan().preparation()).material();
        var ready = restorationPreparation(access, material, applied.nativeVersion().versionId());
        var current = inspect(access, bound(access, material));
        S after;
        if (applied.plan().action().pinned()) after = withdrawPinned(access, ready, applied.nativeVersion().versionId(), current);
        else {
            var desired = restorationProjection(access, ready, applied);
            if (!projectionState(desired).equals(stateJson(plan.restoreTarget()))
                    || !restorationDigest(access, ready, applied.nativeVersion().versionId(), current, desired, false).equals(plan.restorationDigest())) throw invalid();
            after = restore(access, ready, applied.nativeVersion().versionId(), current, desired);
            if (!projectionState(projection(after)).equals(stateJson(plan.restoreTarget()))) throw invalid();
        }
        Long restoredId = applied.plan().action().pinned() || selectedVersionId(after) == null ? applied.nativeVersion().versionId() : selectedVersionId(after);
        return new AppliedItem(applied.plan(), version(access, applied.plan().preparation(), restoredId), observed, head(applied.plan().key(), after));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        if (view.operation() == Operation.APPLY) return super.validateFinalState(access, view);
        var findings = new ArrayList<ValidationIssue>();
        for (var revert : view.reverts().values()) {
            var plan = revert.applied().plan();
            if (!resourceType().equals(plan.key().resourceType())) continue;
            try {
                var material = prepared(access, plan.preparation()).material();
                var current = inspect(access, bound(access, material));
                unchanged(head(plan.key(), current), view.heads().get(plan.key()));
                if (!plan.action().preservesHead() && !projectionState(projection(current)).equals(stateJson(revert.restoreTarget()))) throw invalid();
                if (!plan.action().reusesVersion()) verifyWithdrawn(access, material, revert.applied().nativeVersion().versionId());
                var actual = version(access, plan.preparation(), view.nativeVersions().get(plan.source()).versionId());
                if (!actual.equals(view.nativeVersions().get(plan.source()))) throw invalid();
            } catch (RuntimeException failed) { findings.add(new ValidationIssue(resourceType() + "_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }

    protected final NativeVersion dependency(InstallationMaterial material, ArtifactRef source, Map<ArtifactRef, NativeVersion> versions) {
        var reference = material.dependencies().get(source);
        var version = versions.get(source);
        if (reference == null || version == null || version.versionId() == null || !version.source().equals(source)
                || !version.key().equals(MetadataApplicationSupport.key(reference)) || !version.key().owner().appId().equals(material.appId())
                || version.key().owner().tenantId() != null && !Objects.equals(version.key().owner().tenantId(), material.owner().tenantId())) throw invalid();
        return version;
    }

    @Override protected final P nativePreparation(ReleaseAccess access, InstallationMaterial material, Bound<D> bound) {
        throw new IllegalStateException("AGENT_NATIVE_DEFINITION_REQUIRES_PUBLISHED_DEPENDENCIES");
    }

    @Override protected final Publication<S> publish(ReleaseAccess access, P prepared, S expected) {
        throw new IllegalStateException("AGENT_GRAPH_PUBLICATION_REQUIRES_DEPENDENCY_FACTS");
    }
}
