package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import java.nio.charset.StandardCharsets;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MetadataApplicationModels {
    private MetadataApplicationModels() { }

    public enum Action {
        PUBLISH, PUBLISH_PINNED, REPLACE, REUSE, REUSE_PINNED, BLOCKED;

        public boolean reusesVersion() { return this == REUSE || this == REUSE_PINNED; }
        public boolean pinned() { return this == PUBLISH_PINNED || this == REUSE_PINNED; }
        public boolean preservesHead() { return reusesVersion() || this == PUBLISH_PINNED; }
    }
    public enum Operation { APPLY, REVERT }

    public record ResourceKey(String resourceType, NativeMetadataOwner owner, String resourceCode) {
        public static final Comparator<ResourceKey> ORDER = Comparator.comparing(ResourceKey::resourceType)
                .thenComparing(key -> key.owner().scope())
                .thenComparing(key -> key.owner().appId(), Comparator.nullsFirst(Long::compareTo))
                .thenComparing(key -> key.owner().tenantId(), Comparator.nullsFirst(Long::compareTo))
                .thenComparing(ResourceKey::resourceCode);
        public ResourceKey {
            resourceType = required(resourceType, 128);
            Objects.requireNonNull(owner, "owner");
            resourceCode = required(resourceCode, 256);
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = AbsentHead.class, name = "ABSENT"),
            @JsonSubTypes.Type(value = ExistingHead.class, name = "EXISTING"),
            @JsonSubTypes.Type(value = ScopedAbsentHead.class, name = "SCOPED_ABSENT"),
            @JsonSubTypes.Type(value = NamespaceHead.class, name = "NAMESPACE")})
    public sealed interface TargetHead permits AbsentHead, ExistingHead, ScopedAbsentHead, NamespaceHead {
        ResourceKey key();
    }

    public record AbsentHead(ResourceKey key) implements TargetHead {
        public AbsentHead { Objects.requireNonNull(key, "key"); }
    }

    /** No native identity exists for this code; its shared namespace selection still has a qualified CAS state. */
    public record ScopedAbsentHead(ResourceKey key, NativeMetadataRevision.StateDigest scopeRevision,
            String stateJson, String stateDigest) implements TargetHead {
        public ScopedAbsentHead {
            Objects.requireNonNull(key); Objects.requireNonNull(scopeRevision); stateJson=canonicalState(stateJson);
            if(!new PortableArtifactJson().digest(stateJson).equals(stateDigest)) throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_STATE_MISMATCH");
        }
    }
    /** An owning scope/target namespace has no separate stable native root row. */
    public record NamespaceHead(ResourceKey key, NativeMetadataRevision.StateDigest revision,
            String stateJson, String stateDigest) implements TargetHead {
        public NamespaceHead {
            Objects.requireNonNull(key); Objects.requireNonNull(revision); stateJson=canonicalState(stateJson);
            if(!new PortableArtifactJson().digest(stateJson).equals(stateDigest)) throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_STATE_MISMATCH");
        }
    }
    public record ExistingHead(ResourceKey key,
                               @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
                               NativeMetadataRevision rowRevision, String stateJson, String stateDigest) implements TargetHead {
        public ExistingHead {
            Objects.requireNonNull(key, "key"); positive(resourceId); Objects.requireNonNull(rowRevision, "rowRevision");
            stateJson = canonicalState(stateJson);
            if (!new PortableArtifactJson().digest(stateJson).equals(stateDigest))
                throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_STATE_MISMATCH");
        }
    }

    private static String canonicalState(String state) {
        if (state == null || state.getBytes(StandardCharsets.UTF_8).length > 65_536)
            throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_STATE_TOO_LARGE");
        try {
            String canonical = new PortableArtifactJson().canonicalize(state);
            if (!canonical.startsWith("{") || canonical.getBytes(StandardCharsets.UTF_8).length > 65_536)
                throw new IllegalArgumentException("invalid state");
            return canonical;
        } catch (Exception failure) {
            throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_STATE_INVALID", failure);
        }
    }

    public record NativeVersion(ArtifactRef source, ResourceKey key,
                                @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
                                @JsonSerialize(using = ToStringSerializer.class) Long versionId,
                                NativeMetadataRevision revision, String contentDigest,
                                String dependenciesDigest, String bindingDigest) {
        public NativeVersion {
            Objects.requireNonNull(source, "source"); Objects.requireNonNull(key, "key"); positive(resourceId);
            if (versionId != null) positive(versionId);
            Objects.requireNonNull(revision, "revision"); digest(contentDigest); digest(dependenciesDigest); optionalDigest(bindingDigest);
            if (!source.key().resourceType().equals(key.resourceType()) || !source.key().metadataScope().equals(key.owner().scope().name())
                    || !source.key().resourceCode().equals(key.resourceCode()))
                throw new IllegalArgumentException("METADATA_APPLICATION_RESULT_MISMATCH");
        }
    }

    public record ItemPlan(PreparedArtifact.Reference preparation, List<PreparedArtifact.Reference> dependencies,
                           TargetHead expectedHead, Action action, String semanticDigest,
                           String dependenciesDigest, String bindingDigest, List<ArtifactRef> currentHeadDependencies,
                           NativeVersion reusedVersion, List<ValidationIssue> findings) {
        public ItemPlan {
            Objects.requireNonNull(preparation, "preparation"); Objects.requireNonNull(expectedHead, "expectedHead");
            Objects.requireNonNull(action, "action"); digest(semanticDigest); digest(dependenciesDigest); optionalDigest(bindingDigest);
            dependencies = List.copyOf(dependencies); currentHeadDependencies = List.copyOf(currentHeadDependencies); findings = List.copyOf(findings);
            var key = resourceKey(preparation);
            if (!expectedHead.key().equals(key)) throw new IllegalArgumentException("METADATA_APPLICATION_PLAN_OWNER_MISMATCH");
            Set<ArtifactRef> sources = new java.util.HashSet<>();
            for (var dependency : dependencies) {
                if (!preparation.installationId().equals(dependency.installationId()) || preparation.planRevision() != dependency.planRevision()
                        || !sources.add(dependency.source())) throw new IllegalArgumentException("METADATA_APPLICATION_DEPENDENCY_INVALID");
            }
            if (!sources.containsAll(currentHeadDependencies) || Set.copyOf(currentHeadDependencies).size() != currentHeadDependencies.size())
                throw new IllegalArgumentException("METADATA_APPLICATION_CURRENT_DEPENDENCY_INVALID");
            if (action.reusesVersion() != (reusedVersion != null) || (reusedVersion != null
                    && (!reusedVersion.source().equals(preparation.source()) || !reusedVersion.key().equals(key)
                        || !reusedVersion.contentDigest().equals(semanticDigest) || !Objects.equals(reusedVersion.bindingDigest(), bindingDigest))))
                throw new IllegalArgumentException("METADATA_APPLICATION_REUSE_INVALID");
            if (action != Action.BLOCKED && !findings.isEmpty()) throw new IllegalArgumentException("METADATA_APPLICATION_FINDINGS_BLOCKED");
        }
        public ArtifactRef source() { return preparation.source(); }
        public ResourceKey key() { return resourceKey(preparation); }
        public Long installedVersionId() { return preparation.candidate() == null ? null : preparation.candidate().versionId(); }
    }

    /** Native dependency facts restored from owned history, including versions never imported in a package. */
    public record NativeDependency(ResourceKey key,
                                   @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
                                   @JsonSerialize(using = ToStringSerializer.class) Long versionId,
                                   NativeMetadataRevision revision, String contentDigest, boolean requiresCurrent) {
        public NativeDependency {
            Objects.requireNonNull(key, "key"); positive(resourceId); if (versionId != null) positive(versionId);
            Objects.requireNonNull(revision, "revision"); digest(contentDigest);
        }
    }

    public record RevertItemPlan(AppliedItem applied, TargetHead expectedCurrent, TargetHead restoreTarget,
                                 List<NativeDependency> restoredDependencies, boolean withdrawsCurrent, String restorationDigest,
                                 List<ValidationIssue> findings) {
        public RevertItemPlan {
            Objects.requireNonNull(applied, "applied"); Objects.requireNonNull(expectedCurrent, "expectedCurrent");
            Objects.requireNonNull(restoreTarget, "restoreTarget");
            restoredDependencies = List.copyOf(restoredDependencies); findings = List.copyOf(findings); digest(restorationDigest);
            if (!expectedCurrent.key().equals(applied.plan().key()) || !restoreTarget.key().equals(applied.plan().key())
                    || (applied.plan().action().preservesHead() && (withdrawsCurrent || !expectedCurrent.equals(restoreTarget))))
                throw new IllegalArgumentException("METADATA_APPLICATION_REVERT_SUBJECT_MISMATCH");
        }
        public ResourceKey key() { return applied.plan().key(); }
        public ArtifactRef source() { return applied.plan().source(); }
    }

    public record RuntimeImpactItem(ArtifactRef source, RuntimeImpact impact) {
        public RuntimeImpactItem { Objects.requireNonNull(source); Objects.requireNonNull(impact); }
    }

    public record Preview(int schemaVersion,
                          @JsonSerialize(using = ToStringSerializer.class) Long id,
                          @JsonSerialize(using = ToStringSerializer.class) Long installationId, Operation operation,
                          @JsonSerialize(using = ToStringSerializer.class) Long revertsApplicationId,
                          String digest, Instant expiresAt, List<ItemPlan> items, List<RevertItemPlan> reverts,
                          List<io.saasforge.metadatarelease.port.MetadataApplicationRoutePort.RootVersion> routeVersions, List<RuntimeImpactItem> runtimeImpacts) {
        public Preview(int schemaVersion, Long id, Long installationId, Operation operation, Long revertsApplicationId,
                String digest, Instant expiresAt, List<ItemPlan> items, List<RevertItemPlan> reverts, List<io.saasforge.metadatarelease.port.MetadataApplicationRoutePort.RootVersion> routeVersions) {
            this(schemaVersion, id, installationId, operation, revertsApplicationId, digest, expiresAt, items, reverts, routeVersions,
                    java.util.stream.Stream.concat(items.stream().map(ItemPlan::source), reverts.stream().map(RevertItemPlan::source))
                            .map(source -> new RuntimeImpactItem(source, RuntimeImpact.unavailable())).toList());
        }
        public Preview {
            requireCurrentSchema(schemaVersion); positive(id); positive(installationId); Objects.requireNonNull(operation);
            MetadataApplicationModels.digest(digest); Objects.requireNonNull(expiresAt);
            items = List.copyOf(items); reverts = List.copyOf(reverts); routeVersions = List.copyOf(routeVersions);
            runtimeImpacts = List.copyOf(runtimeImpacts);
            var sources = java.util.stream.Stream.concat(items.stream().map(ItemPlan::source), reverts.stream().map(RevertItemPlan::source))
                    .collect(java.util.stream.Collectors.toSet());
            if (runtimeImpacts.size() != sources.size() || !runtimeImpacts.stream().map(RuntimeImpactItem::source)
                    .collect(java.util.stream.Collectors.toSet()).equals(sources))
                throw new IllegalArgumentException("METADATA_APPLICATION_RUNTIME_IMPACT_SUBJECT_INVALID");
            if ((operation == Operation.REVERT) != (revertsApplicationId != null) || items.size() + reverts.size() > 1000
                    || (operation == Operation.APPLY && (items.isEmpty() || !reverts.isEmpty()))
                    || (operation == Operation.REVERT && (reverts.isEmpty() || !items.isEmpty())))
                throw new IllegalArgumentException("METADATA_APPLICATION_OPERATION_INVALID");
        }
    }

    public static RuntimeImpact runtimeImpact(Preview preview, ArtifactRef source) {
        return preview.runtimeImpacts().stream().filter(value -> value.source().equals(source)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("METADATA_APPLICATION_RUNTIME_IMPACT_SUBJECT_INVALID")).impact();
    }

    public record Confirm(Long previewId, String digest, String idempotencyKey, String reason,
                          Set<ResourceKey> confirmedReplacements) {
        public Confirm {
            positive(previewId); MetadataApplicationModels.digest(digest);
            idempotencyKey = required(idempotencyKey, 128); reason = required(reason, 1000);
            confirmedReplacements = Set.copyOf(confirmedReplacements);
        }
    }

    public record AppliedItem(ItemPlan plan, NativeVersion nativeVersion, TargetHead before, TargetHead after) {
        public AppliedItem {
            Objects.requireNonNull(plan, "plan"); Objects.requireNonNull(nativeVersion, "nativeVersion");
            Objects.requireNonNull(before, "before"); Objects.requireNonNull(after, "after");
            if (!plan.source().equals(nativeVersion.source()) || !plan.key().equals(nativeVersion.key())
                    || !plan.key().equals(before.key()) || !plan.key().equals(after.key())
                    || (before instanceof ExistingHead existing && !existing.resourceId().equals(nativeVersion.resourceId()))
                    || (after instanceof ExistingHead existing && !existing.resourceId().equals(nativeVersion.resourceId())))
                throw new IllegalArgumentException("METADATA_APPLICATION_RESULT_MISMATCH");
        }
    }

    public record Receipt(int schemaVersion,
                          @JsonSerialize(using = ToStringSerializer.class) Long id,
                          @JsonSerialize(using = ToStringSerializer.class) Long installationId, Operation operation,
                          @JsonSerialize(using = ToStringSerializer.class) Long revertsApplicationId,
                          String requestDigest, List<AppliedItem> items, Instant appliedAt,
                          @JsonSerialize(using = ToStringSerializer.class) Long appliedBy, String reason) {
        public Receipt {
            requireCurrentSchema(schemaVersion); positive(id); positive(installationId); Objects.requireNonNull(operation); digest(requestDigest);
            items = List.copyOf(items); Objects.requireNonNull(appliedAt);
            positive(appliedBy); reason = required(reason, 1000);
            if (items.isEmpty() || items.size() > 1000 || (operation == Operation.REVERT) != (revertsApplicationId != null))
                throw new IllegalArgumentException("METADATA_APPLICATION_OPERATION_INVALID");
        }
    }

    public record ApplicationView(Operation operation, Map<ArtifactRef, ItemPlan> plans,
                                  Map<ArtifactRef, RevertItemPlan> reverts, Map<ArtifactRef, NativeVersion> nativeVersions,
                                  Map<ResourceKey, TargetHead> heads) {
        public ApplicationView {
            Objects.requireNonNull(operation, "operation"); plans = Map.copyOf(plans); reverts = Map.copyOf(reverts);
            nativeVersions = Map.copyOf(nativeVersions); heads = Map.copyOf(heads);
            if (plans.size() + reverts.size() > 1000) throw new IllegalArgumentException("METADATA_APPLICATION_FINAL_STATE_TOO_LARGE");
            plans.forEach((source, plan) -> { if (!source.equals(plan.source())) throw new IllegalArgumentException("METADATA_APPLICATION_SOURCE_CONFLICT"); });
            reverts.forEach((source, plan) -> { if (!source.equals(plan.source())) throw new IllegalArgumentException("METADATA_APPLICATION_SOURCE_CONFLICT"); });
            nativeVersions.forEach((source, version) -> { if (!source.equals(version.source())) throw new IllegalArgumentException("METADATA_APPLICATION_SOURCE_CONFLICT"); });
            heads.forEach((key, head) -> { if (!key.equals(head.key())) throw new IllegalArgumentException("METADATA_APPLICATION_HEAD_OWNER_MISMATCH"); });
        }
    }

    private static ResourceKey resourceKey(PreparedArtifact.Reference reference) {
        return new ResourceKey(reference.source().key().resourceType(), reference.owner(), reference.source().key().resourceCode());
    }
    private static void requireCurrentSchema(int version) {
        if (version != 2) throw new IllegalArgumentException("METADATA_APPLICATION_SCHEMA_UNSUPPORTED");
    }

    /** Immutable current-format application action facts; unsupported schemas are rejected. */
    public record HistoryEntry(int schemaVersion,
                               @JsonSerialize(using = ToStringSerializer.class) Long id,
                               @JsonSerialize(using = ToStringSerializer.class) Long installationId,
                               Operation operation,
                               @JsonSerialize(using = ToStringSerializer.class) Long revertsApplicationId,
                               String requestDigest, Instant appliedAt,
                               @JsonSerialize(using = ToStringSerializer.class) Long appliedBy,
                               String reason, Receipt current) {
        public HistoryEntry {
            requireCurrentSchema(schemaVersion); positive(id); positive(installationId); Objects.requireNonNull(operation); digest(requestDigest);
            Objects.requireNonNull(appliedAt); positive(appliedBy); reason=required(reason,1000); Objects.requireNonNull(current);
            if (!current.id().equals(id) || !current.installationId().equals(installationId) || current.operation()!=operation
                    || !Objects.equals(current.revertsApplicationId(),revertsApplicationId) || !current.requestDigest().equals(requestDigest)
                    || !current.appliedAt().equals(appliedAt) || !current.appliedBy().equals(appliedBy) || !current.reason().equals(reason))
                throw new IllegalArgumentException("METADATA_APPLICATION_HISTORY_INVALID");
        }
        public static HistoryEntry current(Receipt value) {
            return new HistoryEntry(2,value.id(),value.installationId(),value.operation(),value.revertsApplicationId(),
                    value.requestDigest(),value.appliedAt(),value.appliedBy(),value.reason(),value);
        }
    }

    public record ApplicationPage<T>(List<T> items, long total, int pageNo, int pageSize) {
        public ApplicationPage { items = List.copyOf(items); }
    }

    private static void positive(Long value) {
        if (value == null || value <= 0) throw new IllegalArgumentException("METADATA_APPLICATION_ID_INVALID");
    }
    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            throw new IllegalArgumentException("METADATA_APPLICATION_VALUE_INVALID");
        return value.trim();
    }
    private static void digest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("METADATA_APPLICATION_DIGEST_INVALID");
    }
    private static void optionalDigest(String value) { if (value != null) digest(value); }
}
