package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.cache.port.CachePolicyRepository;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.application.CachePolicyInstallationService.Prepared;
import io.saasforge.cache.application.CachePolicyInstallationService.Projection;
import io.saasforge.cache.application.CachePolicyInstallationService.State;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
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
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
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
import java.util.Optional;
import java.util.Set;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.conflict;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.installation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** One portable-material protocol; cache owns policy validation, publication, generations and default restoration. */
public final class CachePolicyMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final CachePolicyInstallationService service;
    private final CachePolicyRepository policies;
    private final CachePolicyMetadataSchema schema;
    private final InstallationMaterialRepository materials;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CachePolicyMetadataContributor(CachePolicyInstallationService service, CachePolicyMetadataSchema schema,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock, CachePolicyRepository policies) {
        this.policies = Objects.requireNonNull(policies);
        this.service = Objects.requireNonNull(service); this.schema = Objects.requireNonNull(schema);
        this.materials = Objects.requireNonNull(materials); this.json = Objects.requireNonNull(json);
        this.mapper = Objects.requireNonNull(mapper).rebuild().build().rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
    }
    @Override public String resourceType() { return "CACHE_POLICY"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 40; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "GLOBAL"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }

    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(access, request.key());
        var owner = new NativeMetadataOwner(MetadataScope.valueOf(request.key().metadataScope()), request.key().metadataScope().equals("GLOBAL") ? null : access.appId(), null);
        var revision = service.exportRevision(access.securityContext(), owner, request.key().resourceCode(), request.localVersionId());
        var payload = revision.snapshot().canonicalJson();
        var capabilities = List.of(capability(request.key().resourceCode()));
        var version = Long.toString(revision.versionNo());
        var digest = json.artifactDigest(request.key(), request.originDomain(), version, 1, payload, List.of(), List.of(), capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(request.key(), request.originDomain(), version, digest), 1, payload,
                List.of(), List.of(), capabilities, List.of());
    }

    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            read(scope.access(), input.artifact());
            if (!input.dependencies().isEmpty() || !input.bindings().isEmpty()) throw conflict("CACHE_INPUT_INVALID");
            return valid(input.artifact().ref());
        } catch (ApplicationException failure) {
            if (failure.errorType() != ErrorType.CONFLICT) throw failure;
            return rejected(input.artifact().ref());
        } catch (IllegalArgumentException | IllegalStateException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var report = validate(scope, input.nativeValidationInput());
        if (report.valid()) {
            try { nativePrepared(scope.access(), input.material()); }
            catch (IllegalArgumentException | IllegalStateException failure) { report = rejected(input.material().artifact().ref()); }
        }
        return OwnedPreparationEvidence.checkedPortable(scope, input, report, contractVersion(), clock);
    }
    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        OwnedPreparationEvidence.requireScope(scope, new InstallInput(prepared.material(), Optional.of(prepared)));
        if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() != null) throw conflict("CACHE_PREPARATION_INVALID");
        nativePrepared(scope.access(), prepared.material());
        return valid(prepared.reference());
    }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("cache:policy:write")) {
            throw new IllegalArgumentException("CACHE_POLICY_PERMISSION_DENIED");
        }
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = effective(plan.key(), projection(plan.expectedHead()));
        var proposed = plan.action().preservesHead() ? before : nativePrepared(access, prepared(access, plan.preparation()).material()).policy();
        return impact(before, proposed);
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var target = projection(plan.restoreTarget());
        var proposed = target.runtime() == null && plan.key().owner().scope().equals(MetadataScope.APP)
                ? restoredInherited(plan.key(), packagePlans) : effective(plan.key(), target);
        return impact(effective(plan.key(), projection(plan.expectedCurrent())), proposed);
    }
    private CachePolicy restoredInherited(ResourceKey key, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var global = packagePlans.values().stream().filter(item -> item.key().resourceType().equals(resourceType())
                && item.key().owner().scope().equals(MetadataScope.GLOBAL) && item.key().resourceCode().equals(key.resourceCode())).toList();
        if (global.size() > 1) throw conflict("RUNTIME_IMPACT_SUBJECT_INVALID");
        if (global.isEmpty()) return effective(key, new Projection(null, null, null, null));
        return effective(global.getFirst().key(), projection(global.getFirst().restoreTarget()));
    }
    private CachePolicy effective(ResourceKey key, Projection projection) {
        if (projection.runtime() != null) return projection.runtime().policy();
        if (key.owner().scope().equals(MetadataScope.APP)) {
            var inherited = policies.findGlobal(key.resourceCode());
            if (inherited.isPresent()) return inherited.orElseThrow().policy();
        }
        var policy = service.sceneContract(key.resourceCode()).get("defaultPolicy");
        if (!(policy instanceof CachePolicy actual)) throw conflict("RUNTIME_IMPACT_UNAVAILABLE");
        return actual;
    }
    private static RuntimeImpact impact(CachePolicy before, CachePolicy proposed) {
        return RuntimeImpact.known(new RuntimeImpact.Effect(RuntimeImpact.Field.CACHE_MODE,
                        new RuntimeImpact.TextValue(before.mode().name()), new RuntimeImpact.TextValue(proposed.mode().name())),
                ttl(RuntimeImpact.Field.CACHE_LOCAL_TTL_MILLIS, before.localTtl(), proposed.localTtl()),
                ttl(RuntimeImpact.Field.CACHE_REDIS_TTL_MILLIS, before.redisTtl(), proposed.redisTtl()),
                ttl(RuntimeImpact.Field.CACHE_NEGATIVE_TTL_MILLIS, before.negativeTtl(), proposed.negativeTtl()));
    }
    private static RuntimeImpact.Effect ttl(RuntimeImpact.Field field, java.time.Duration before, java.time.Duration proposed) {
        return new RuntimeImpact.Effect(field, new RuntimeImpact.MillisecondsValue(Long.toString(before.toMillis())),
                new RuntimeImpact.MillisecondsValue(Long.toString(proposed.toMillis())));
    }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var owned = nativePrepared(access, prepared.material());
        var state = service.inspect(access.securityContext(), owned);
        var expected = head(key(prepared), state);
        try {
            verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared);
            String semantic = schema.snapshot(owned.policy()).digest();
            var reused = state.runtime() != null && state.runtime().policy().equals(owned.policy())
                    ? version(access, prepared.reference(), state.publication().id(), state.publication().publishedRevisionId()) : null;
            return new ItemPlan(prepared.reference(), List.of(), expected,
                    reused != null ? Action.REUSE : state.publication() == null || state.publication().publishedRevisionId() == null ? Action.PUBLISH : Action.REPLACE,
                    semantic, prepared.material().dependenciesDigest(), null, List.of(), reused, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation());
        var prepared = prepared(access, plan.preparation());
        verify(new InstallScope(access, installationId, plan.preparation().planRevision()), prepared);
        if (!schema.snapshot(nativePrepared(access, prepared.material()).policy()).digest().equals(plan.semanticDigest())) throw conflict("CACHE_CONTENT_CHANGED");
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access);
        return head(plan.key(), service.inspect(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access);
        return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidate(access, installationId, plan);
        var owned = nativePrepared(access, prepared(access, plan.preparation()).material());
        var current = service.inspect(access.securityContext(), owned);
        unchanged(head(plan.key(), current), observed);
        if (plan.action().reusesVersion()) {
            var actual = version(access, plan.preparation(), current.publication().id(), current.publication().publishedRevisionId());
            if (!actual.equals(plan.reusedVersion())) throw conflict("CACHE_REUSE_CHANGED");
            return new AppliedItem(plan, actual, observed, observed);
        }
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw conflict("CACHE_ACTION_UNSUPPORTED");
        var published = service.publish(access.securityContext(), owned, current);
        return new AppliedItem(plan, version(access, plan.preparation(), published.after().publication().id(), published.revisionId()),
                observed, head(plan.key(), published.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access);
        var findings = new ArrayList<ValidationIssue>();
        for (var nativeVersion : view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(nativeVersion.source()) : view.reverts().get(nativeVersion.source()).applied().plan();
            try {
                var actual = version(access, plan.preparation(), nativeVersion.resourceId(), nativeVersion.versionId());
                if (!actual.equals(nativeVersion)) throw conflict("CACHE_NATIVE_VERSION_CHANGED");
                unchanged(inspectHead(access, plan), view.heads().get(plan.key()));
                if (view.operation() == Operation.APPLY) {
                    var selectedHead = view.heads().get(plan.key());
                    if (!(selectedHead instanceof ExistingHead existing)
                            || !Objects.equals(existing.resourceId(), nativeVersion.resourceId())
                            || !Objects.equals(projection(existing).selectedRevisionId(), nativeVersion.versionId())) {
                        throw conflict("CACHE_HEAD_CHANGED");
                    }
                    if (!Objects.equals(plan.semanticDigest(), actual.contentDigest())) {
                        throw conflict("CACHE_INSTALLED_CONTENT_CHANGED");
                    }
                }
            } catch (RuntimeException failure) { findings.add(new ValidationIssue("CACHE_POLICY_FINAL_STATE_INVALID", nativeVersion.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access);
        var current = inspectHead(access, applied.plan());
        unchanged(current, receiptFinalHead);
        if (applied.plan().action().preservesHead()) return new RevertItemPlan(applied, current, current, List.of(), false, json.digestValue(current), List.of());
        var previous = projection(applied.before());
        var desired = new Projection(((ExistingHead) current).resourceId(), previous.authoredDraftRevisionId(), previous.selectedRevisionId(), previous.runtime());
        service.validateRestoration(access.securityContext(), nativePrepared(access, prepared(access, applied.plan().preparation()).material()), desired);
        var target = projectionHead(applied.plan().key(), (ExistingHead) current, desired);
        return new RevertItemPlan(applied, current, target, List.of(), desired.selectedRevisionId() == null,
                json.digestValue(List.of(applied.nativeVersion(), desired)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        if (!access.securityContext().hasExplicitPermission("cache:policy:restore")) throw new IllegalArgumentException("CACHE_POLICY_PERMISSION_DENIED");
        unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        if (!plan.applied().plan().action().preservesHead()) service.validateRestoration(access.securityContext(),
                nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material()), projection(plan.restoreTarget()));
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidateRevert(access, installationId, plan, java.util.Map.of());
        var item = plan.applied().plan();
        var owned = nativePrepared(access, prepared(access, item.preparation()).material());
        var current = service.inspect(access.securityContext(), owned);
        unchanged(head(item.key(), current), observed);
        if (item.action().preservesHead()) return new AppliedItem(item, plan.applied().nativeVersion(), observed, observed);
        var restored = service.restore(access.securityContext(), owned, current, projection(plan.restoreTarget()));
        return new AppliedItem(item, version(access, item.preparation(), current.publication().id(), plan.applied().nativeVersion().versionId()), observed, head(item.key(), restored));
    }

    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        var policy = read(access, material.artifact());
        return service.prepare(access.securityContext(), material.owner(), material.nativeReference(), material.artifact().ref().key().resourceCode(), policy);
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var stored = materials.prepared(scope, reference.materialId()).orElseThrow(() -> conflict("MATERIAL_MISSING"));
        if (!stored.reference().equals(reference)) throw conflict("MATERIAL_CHANGED");
        return stored;
    }
    private CachePolicy read(ReleaseAccess access, PortableArtifact artifact) {
        requireKey(access, artifact.ref().key());
        if (artifact.schemaVersion() != 1 || !artifact.dependencies().isEmpty() || !artifact.environmentRequirements().isEmpty()
                || !artifact.attachments().isEmpty() || !artifact.capabilities().equals(List.of(capability(artifact.ref().key().resourceCode())))) throw conflict("CACHE_CONTRACT_CHANGED");
        if (!json.artifactDigest(artifact.ref().key(), artifact.ref().originDomain(), artifact.ref().version(), artifact.schemaVersion(),
                artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw conflict("CACHE_DIGEST_CHANGED");
        return schema.policy(schema.encode(artifact.schemaVersion(), artifact.payloadJson()));
    }
    private CapabilityRequirement capability(String scene) {
        var contract = service.sceneContract(scene);
        return new CapabilityRequirement("CACHE_SCENE", scene, contract.get("codecVersion").toString(), json.digestValue(contract));
    }
    private void requireKey(ReleaseAccess access, ArtifactKey key) {
        if (!key.resourceType().equals(resourceType()) || !descriptor().scopes().contains(key.metadataScope())
                || !key.metadataScope().equals("GLOBAL") && !access.appCode().equals(key.appCode())) throw conflict("CACHE_SCOPE_MISMATCH");
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long headId, Long revisionId) {
        var revision = service.exportRevision(access.securityContext(), reference.owner(), reference.source().key().resourceCode(), revisionId);
        return new NativeVersion(reference.source(), key(reference), headId, revision.id(), new NativeMetadataRevision.StateDigest(revision.snapshot().digest()),
                revision.snapshot().digest(), json.digestValue(List.of()), null);
    }
    private TargetHead head(ResourceKey key, State state) {
        if (state.publication() == null) return new AbsentHead(key);
        String content = json.canonicalJson(mapper.valueToTree(state.projection()));
        return new ExistingHead(key, state.publication().id(), new NativeMetadataRevision.StateDigest(json.digestValue(state)), content, json.digest(content));
    }
    private ExistingHead projectionHead(ResourceKey key, ExistingHead actual, Projection projection) {
        var content = json.canonicalJson(mapper.valueToTree(projection));
        return new ExistingHead(key, actual.resourceId(), actual.rowRevision(), content, json.digest(content));
    }
    private Projection projection(TargetHead head) {
        if (head instanceof AbsentHead) return new Projection(null, null, null, null);
        try { return mapper.readValue(((ExistingHead) head).stateJson(), Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("CACHE_POLICY_STATE_INVALID", failure); }
    }
    private ValidationReport valid(Object evidence) { return new ValidationReport(List.of(), json.digestValue(evidence)); }
    private ValidationReport rejected(ArtifactRef reference) {
        return new ValidationReport(List.of(new ValidationIssue("CACHE_POLICY_TARGET_VALIDATION_FAILED", reference.key().resourceCode(), "$.payload")), json.digestValue(reference));
    }
    private static void requireInstallation(Long installationId, PreparedArtifact.Reference reference) {
        if (!Objects.equals(installationId, reference.installationId())) throw conflict("INSTALLATION_MISMATCH");
    }
}
