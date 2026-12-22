package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService.Content;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService.Prepared;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService.Projection;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService.State;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.metadata.installation.NativeInstallationReference;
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
import io.saasforge.metadatarelease.core.model.ArtifactRef;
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
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Profile keeps native version allocation and pure definition checks; no runtime request is manufactured for release. */
public final class FileParseProfileMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final FileParseProfileInstallationService service;
    private final FileParseProfilePortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;
    public FileParseProfileMetadataContributor(FileParseProfileInstallationService service, FileParseProfilePortableArtifactExporter exporter,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter); this.materials = Objects.requireNonNull(materials);
        this.json = Objects.requireNonNull(json); this.mapper = JsonContractSupport.strictCopy(Objects.requireNonNull(mapper)).rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
    }
    @Override public String resourceType() { return "FILE_PARSE_PROFILE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 65; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return exporter.exportDependency(access, reference); }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("file-parsing:profile:publish")) throw invalid();
    }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            authorize(scope.access());
            if (!input.dependencies().isEmpty() || !input.bindings().isEmpty()) throw invalid();
            var content = read(scope.access(), input.artifact());
            service.validateDefinition(scope.access().securityContext(), new NativeMetadataOwner(MetadataScope.APP, scope.access().appId(), null), content);
            return valid(content);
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
        if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() != null) throw invalid();
        try { return valid(nativePrepared(scope.access(), prepared.material()).content()); }
        catch (IllegalArgumentException | IllegalStateException failure) { return rejected(prepared.material().artifact().ref()); }
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = projection(plan.expectedHead());
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(before), plan.action().preservesHead() ? runtimeEnabled(before) : true));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return RuntimeImpact.known(RuntimeImpact.enabled(runtimeEnabled(projection(plan.expectedCurrent())), runtimeEnabled(projection(plan.restoreTarget()))));
    }
    private static boolean runtimeEnabled(Projection value) { return value.profile() != null && value.profile().status() == FileParseProfile.Status.ACTIVE && value.current() != null; }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var actual = nativePrepared(access, prepared.material()); var state = service.inspect(access.securityContext(), actual.owner(), actual.content().profileCode());
        var expected = head(key(prepared), state);
        try {
            if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            String digest = service.contentDigest(actual.content()); NativeVersion reused = null;
            if (state.projection().profile() != null && state.projection().profile().status() == FileParseProfile.Status.ACTIVE && state.projection().current() != null) {
                var current = version(access, prepared.reference(), state.projection().current().id());
                if (current.contentDigest().equals(digest)) reused = current;
            }
            return new ItemPlan(prepared.reference(), List.of(), expected, reused != null ? Action.REUSE : state.projection().current() == null ? Action.PUBLISH : Action.REPLACE,
                    digest, prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), List.of(), reused, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation());
        var prepared = prepared(access, plan.preparation());
        if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()
                || !plan.semanticDigest().equals(service.contentDigest(nativePrepared(access, prepared.material()).content()))
                || !plan.dependenciesDigest().equals(prepared.material().dependenciesDigest()) || !plan.bindingDigest().equals(prepared.material().bindingDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); var prepared = nativePrepared(access, prepared(access, plan.preparation()).material());
        return head(plan.key(), service.inspect(access.securityContext(), prepared.owner(), prepared.content().profileCode()));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidate(access, installationId, plan);

        var prepared = nativePrepared(access, prepared(access, plan.preparation()).material()); var current = service.inspect(access.securityContext(), prepared.owner(), prepared.content().profileCode());
        unchanged(head(plan.key(), current), observed); unchanged(plan.expectedHead(), observed);
        if (plan.action().reusesVersion()) {
            var selected = version(access, plan.preparation(), plan.reusedVersion().versionId());
            if (!selected.equals(plan.reusedVersion())) throw invalid();
            return new AppliedItem(plan, selected, observed, observed);
        }
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var applied = service.publish(access.securityContext(), prepared, current);
        return new AppliedItem(plan, version(access, plan.preparation(), applied.published().profileVersionId()), observed, head(plan.key(), applied.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        var findings = new ArrayList<ValidationIssue>();
        for (var actual : view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(actual.source()) : view.reverts().get(actual.source()).applied().plan();
            try {
                if (!version(access, plan.preparation(), actual.versionId()).equals(actual) || !plan.semanticDigest().equals(actual.contentDigest())) throw invalid();
                unchanged(inspectHead(access, plan), view.heads().get(plan.key()));
                var projection = projection(view.heads().get(plan.key()));
                if (view.operation() == Operation.APPLY && (projection.profile() == null || projection.profile().status() != FileParseProfile.Status.ACTIVE
                        || projection.current() == null || !projection.current().id().equals(actual.versionId()))) throw invalid();
                if (view.operation() == Operation.REVERT && !projection.equals(projection(view.reverts().get(actual.source()).restoreTarget()))) throw invalid();
            } catch (RuntimeException failure) { findings.add(new ValidationIssue("FILE_PARSE_PROFILE_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); var current = inspectHead(access, applied.plan()); unchanged(current, receiptFinalHead);
        if (applied.plan().action().preservesHead()) return new RevertItemPlan(applied, current, current, List.of(), false, json.digestValue(current), List.of());
        var prepared = nativePrepared(access, prepared(access, applied.plan().preparation()).material()); var desired = projection(applied.before());
        service.validateRestoration(access.securityContext(), prepared, applied.nativeVersion().versionId(), service.inspect(access.securityContext(), prepared.owner(), prepared.content().profileCode()), desired);
        var actual = (ExistingHead) current; String state = json.canonicalJson(desired);
        var target = new ExistingHead(applied.plan().key(), actual.resourceId(), actual.rowRevision(), state, json.digest(state));
        return new RevertItemPlan(applied, current, target, List.of(), desired.current() == null || desired.profile().status() != FileParseProfile.Status.ACTIVE,
                json.digestValue(List.of(applied.nativeVersion(), desired)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation()); unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        if (!plan.applied().plan().action().preservesHead()) {
            var prepared = nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material());
            service.validateRestoration(access.securityContext(), prepared, plan.applied().nativeVersion().versionId(), service.inspect(access.securityContext(), prepared.owner(), prepared.content().profileCode()), projection(plan.restoreTarget()));
        }
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> precedingVersions) {
        revalidateRevert(access, installationId, plan, java.util.Map.of());
        var item = plan.applied().plan(); var prepared = nativePrepared(access, prepared(access, item.preparation()).material());
        var current = service.inspect(access.securityContext(), prepared.owner(), prepared.content().profileCode()); unchanged(head(item.key(), current), observed);
        if (item.action().preservesHead()) return new AppliedItem(item, version(access, item.preparation(), plan.applied().nativeVersion().versionId()), observed, observed);
        var after = service.restore(access.securityContext(), prepared, plan.applied().nativeVersion().versionId(), current, projection(plan.restoreTarget()));
        return new AppliedItem(item, version(access, item.preparation(), plan.applied().nativeVersion().versionId()), observed, head(item.key(), after));
    }
    private Content read(ReleaseAccess access, PortableArtifact artifact) {
        var key = artifact.ref().key();
        if (!key.resourceType().equals(resourceType()) || !key.metadataScope().equals("APP") || !access.appCode().equals(key.appCode()) || artifact.schemaVersion() != 1
                || !artifact.dependencies().isEmpty() || !artifact.attachments().isEmpty() || !artifact.environmentRequirements().isEmpty()
                || !artifact.capabilities().equals(List.of(FileParseProfilePortableArtifactExporter.profileCapability()))
                || !json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), artifact.schemaVersion(), artifact.payloadJson(),
                        artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        try {
            var content = mapper.readValue(artifact.payloadJson(), Content.class);
            if (content == null || !content.profileCode().equals(key.resourceCode())) throw invalid();
            return content;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        var content = read(access, material.artifact());
        if (!material.owner().equals(new NativeMetadataOwner(MetadataScope.APP, access.appId(), null)) || !material.bindings().isEmpty()
                || !material.dependencies().isEmpty() || !material.files().isEmpty()) throw invalid();
        return service.prepare(access.securityContext(), material.owner(), new NativeInstallationReference(material.installationId(), material.planRevision(), material.materialDigest()), content);
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var actual = materials.prepared(scope, reference.materialId()).orElseThrow(FileParseProfileMetadataContributor::invalid);
        if (!actual.reference().equals(reference)) throw invalid(); return actual;
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long versionId) {
        var material = prepared(access, reference).material(); var source = service.export(access.securityContext(), material.owner(), reference.source().key().resourceCode(), versionId);
        return new NativeVersion(reference.source(), key(reference), source.publication().stored().version().profileId(), versionId,
                new NativeMetadataRevision.Counter(source.publication().stored().rowVersionNo()), service.contentDigest(source.content()), material.dependenciesDigest(), material.bindingDigest());
    }
    private TargetHead head(ResourceKey key, State state) {
        if (state.identityId() == null) return new AbsentHead(key);
        String projection = json.canonicalJson(state.projection());
        return new ExistingHead(key, state.identityId(), new NativeMetadataRevision.StateDigest(service.stateDigest(state)), projection, json.digest(projection));
    }
    private Projection projection(TargetHead head) {
        if (head instanceof AbsentHead) return new Projection(null, List.of(), null);
        try { return mapper.readValue(((ExistingHead) head).stateJson(), Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private ValidationReport valid(Object value) { return new ValidationReport(List.of(), json.digestValue(value)); }
    private ValidationReport rejected(Object value) { return new ValidationReport(List.of(new ValidationIssue("FILE_PARSE_PROFILE_TARGET_VALIDATION_FAILED", resourceType(), "$.payload")), json.digestValue(value)); }
    private static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!Objects.equals(id, reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FILE_PARSE_PROFILE_RELEASE_INVALID"); }
}
