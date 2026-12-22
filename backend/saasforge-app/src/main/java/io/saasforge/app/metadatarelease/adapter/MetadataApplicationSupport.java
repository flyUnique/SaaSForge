package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationDigest;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Exact native identities and complete opaque state; resource IDs never select a source version. */
final class MetadataApplicationSupport {
    static final MetadataApplicationDigest DIGEST = new MetadataApplicationDigest();
    private static final PortableArtifactJson CANONICAL = new PortableArtifactJson();
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules()
            .addModule(new NativeMetadataRevisionJsonModule())
            .addModule(new SimpleModule().addSerializer(Long.class, ToStringSerializer.instance)).build();

    private MetadataApplicationSupport() { }

    static ResourceKey key(PreparedArtifact prepared) { return key(prepared.reference()); }
    static ResourceKey key(PreparedArtifact.Reference reference) {
        return new ResourceKey(reference.source().key().resourceType(), reference.owner(), reference.source().key().resourceCode());
    }
    static Long resourceId(ItemPlan plan) {
        return existing(plan.expectedHead()).resourceId();
    }
    static ExistingHead existing(TargetHead head) {
        if (!(head instanceof ExistingHead value)) throw conflict("RESOURCE_MISSING");
        return value;
    }
    static PreparedArtifact.Reference candidate(PreparedArtifact prepared) {
        if (prepared.candidate() == null) throw conflict("CANDIDATE_MISSING");
        return prepared.reference();
    }
    static ExistingHead head(ResourceKey key, Long id, long counter, Object nativeHead) {
        ObjectNode state = JSON.valueToTree(nativeHead);
        // Concurrency is a separate native fact, not part of the desired restored content.
        state.remove("versionNo");
        String encoded = CANONICAL.canonicalJson(state);
        return new ExistingHead(key, id, new NativeMetadataRevision.Counter(counter), encoded, CANONICAL.digest(encoded));
    }
    static <T> T nativeHead(TargetHead head, Class<T> type) {
        var value = existing(head);
        if (!(value.rowRevision() instanceof NativeMetadataRevision.Counter counter)) throw conflict("REVISION_MISMATCH");
        try {
            ObjectNode state = (ObjectNode) JSON.readTree(value.stateJson());
            state.put("versionNo", counter.value());
            return JSON.treeToValue(state, type);
        } catch (Exception failure) {
            throw new IllegalArgumentException("METADATA_APPLICATION_NATIVE_STATE_INVALID", failure);
        }
    }
    static List<PreparedArtifact.Reference> dependencies(PreparedArtifact prepared) {
        return prepared.material().dependencies().values().stream()
                .sorted(Comparator.comparing(PreparedArtifact.Reference::source, ArtifactRef.IDENTITY_COMPARATOR)).toList();
    }
    static ItemPlan dependency(PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> plans,
            String type, Long installedVersionId) {
        var matches = dependencies(prepared).stream().filter(reference -> reference.source().key().resourceType().equals(type)
                && reference.candidate() != null && reference.candidate().versionId().equals(installedVersionId)).toList();
        if (matches.size() != 1) throw conflict("DEPENDENCY_MISSING");
        var selected = plans.get(matches.getFirst().source());
        if (selected == null || !selected.preparation().equals(matches.getFirst())) throw conflict("DEPENDENCY_MISSING");
        if (selected.action() == Action.BLOCKED) throw conflict("DEPENDENCY_BLOCKED");
        return selected;
    }
    static NativeVersion nativeDependency(ItemPlan plan, Map<ArtifactRef, NativeVersion> versions,
            String type, Long installedVersionId) {
        var matches = plan.dependencies().stream().filter(reference -> reference.source().key().resourceType().equals(type)
                && reference.candidate() != null && reference.candidate().versionId().equals(installedVersionId)).toList();
        if (matches.size() != 1) throw conflict("DEPENDENCY_MISSING");
        var reference = matches.getFirst();
        var selected = versions.get(reference.source());
        if (selected == null || !selected.source().equals(reference.source()) || !selected.key().equals(key(reference)))
            throw conflict("DEPENDENCY_MISSING");
        return selected;
    }
    static ItemPlan plan(PreparedArtifact prepared, TargetHead head, Action action, String semantic,
            String binding, List<ArtifactRef> currentDependencies, NativeVersion reuse) {
        return new ItemPlan(prepared.reference(), dependencies(prepared), head, action, semantic,
                prepared.material().dependenciesDigest(), binding, currentDependencies, reuse, List.of());
    }
    static ItemPlan blocked(PreparedArtifact prepared, TargetHead head, RuntimeException failure) {
        if (failure instanceof ApplicationException application && application.errorType() == ErrorType.FORBIDDEN) throw failure;
        String code = failure instanceof ApplicationException application ? application.errorCode() : failure.getMessage();
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,119}")) throw failure;
        if (code.contains("FORBIDDEN") || code.contains("PERMISSION") || code.contains("PRIVILEGED")) throw failure;
        return new ItemPlan(prepared.reference(), dependencies(prepared), head, Action.BLOCKED,
                prepared.material().materialDigest(), prepared.material().dependenciesDigest(), null, List.of(), null,
                List.of(new ValidationIssue(code, prepared.reference().source().key().resourceCode(), "$.resources")));
    }
    static Action action(Long currentVersion, boolean reusable) {
        return reusable ? Action.REUSE : currentVersion == null ? Action.PUBLISH : Action.REPLACE;
    }
    static NativeVersion version(ItemPlan plan, Long resourceId, Long versionId, long counter,
            String semantic, String dependencyDigest) {
        return new NativeVersion(plan.source(), plan.key(), resourceId, versionId, new NativeMetadataRevision.Counter(counter),
                semantic, dependencyDigest, plan.bindingDigest());
    }
    static ValidationReport validation(List<ValidationIssue> issues, Object evidence) {
        return new ValidationReport(issues, DIGEST.of(evidence));
    }
    static void unchanged(TargetHead actual, TargetHead expected) {
        if (!actual.equals(expected)) throw conflict("HEAD_CHANGED");
    }
    static NativeInstallationReference installation(PreparedArtifact.Reference reference) {
        return new NativeInstallationReference(reference.installationId(), reference.planRevision(), reference.materialDigest());
    }
    static ApplicationException conflict(String suffix) {
        String code = "METADATA_APPLICATION_" + suffix;
        return new ApplicationException(ErrorType.CONFLICT, code, code);
    }
}
