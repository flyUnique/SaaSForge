package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.ReleaseDependencyGraph;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationPage;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Exact prepared inputs, external revalidation, then one database transaction for the whole application. */
public final class MetadataApplicationService {
    private final MetadataApplicationRegistry registry;
    private final ReleaseInstallationRepository installations;
    private final InstallationMaterialRepository materials;
    private final MetadataApplicationRepository repository;
    private final MetadataApplicationRoutePort routes;
    private final MetadataApplicationUsagePort usage;
    private final MetadataApplicationDigest digest;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final LongSupplier ids;
    private final MetadataFinalStateValidator finalState = new MetadataFinalStateValidator();
    private final MetadataRevertPlanner revertPlanner = new MetadataRevertPlanner();
    private final LiveReleaseAuthorizationPort authorization;

    public MetadataApplicationService(MetadataApplicationRegistry registry, ReleaseInstallationRepository installations,
            InstallationMaterialRepository materials, MetadataApplicationRepository repository, MetadataApplicationRoutePort routes,
            MetadataApplicationUsagePort usage, MetadataApplicationDigest digest,
            PlatformTransactionManager transactionManager, Clock clock, LongSupplier ids, LiveReleaseAuthorizationPort authorization) {
        this.registry = Objects.requireNonNull(registry); this.installations = Objects.requireNonNull(installations);
        this.materials = Objects.requireNonNull(materials); this.repository = Objects.requireNonNull(repository);
        this.routes = Objects.requireNonNull(routes); this.usage = Objects.requireNonNull(usage);
        this.digest = Objects.requireNonNull(digest);
        this.clock = Objects.requireNonNull(clock); this.ids = Objects.requireNonNull(ids);
        this.transactions = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.transactions.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.transactions.setTimeout(30);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public Preview previewApply(ReleaseAccess original, Long installationId) {
        var access = liveAccess(original, MetadataApplicationPermissions.APPLY);
        requireOutsideTransaction(); MetadataApplicationPermissions.require(access, MetadataApplicationPermissions.APPLY);
        var snapshot = snapshot(access, installationId, true);
        Map<ArtifactRef, ItemPlan> planned = new LinkedHashMap<>();
        for (var prepared : snapshot.ordered()) {
            var contributor = registry.require(prepared.reference().source().key().resourceType());
            contributor.authorize(access);
            var item = access.requireExecutionFence().probe(() -> contributor.preview(access, installationId, prepared, Map.copyOf(planned)));
            if (!item.preparation().equals(prepared.reference())
                    || !Set.copyOf(item.dependencies()).equals(Set.copyOf(prepared.material().dependencies().values())))
                throw failure("CONTRIBUTOR_MISMATCH");
            if (planned.putIfAbsent(item.source(), item) != null) throw failure("SOURCE_CONFLICT");
        }
        var items = List.copyOf(planned.values());
        requireFinalChoices(items, Map.of());
        return savePreview(access, installationId, Operation.APPLY, null, snapshot, items, List.of());
    }

    public Preview previewRevert(ReleaseAccess originalAccess, Long applicationId) {
        var access = liveAccess(originalAccess, MetadataApplicationPermissions.REVERT);
        requireOutsideTransaction(); MetadataApplicationPermissions.require(access, MetadataApplicationPermissions.REVERT);
        var original = original(access, applicationId);
        var snapshot = snapshot(access, original.installationId(), false);
        Map<ResourceKey, TargetHead> finalHeads = new LinkedHashMap<>();
        original.items().forEach(item -> finalHeads.put(item.plan().key(), item.after()));
        var packageItems = original.items().stream().collect(Collectors.toUnmodifiableMap(item -> item.plan().source(), item -> item));
        Map<ArtifactRef, RevertItemPlan> planned = new LinkedHashMap<>();
        for (var applied : original.items()) {
            var contributor = contributor(applied.plan()); contributor.authorize(access);
            var finalHead = finalHeads.get(applied.plan().key());
            if (!contributor.inspectHead(access, applied.plan()).equals(finalHead)) throw failure("HEAD_CHANGED");
            var plan = access.requireExecutionFence().probe(() -> contributor.previewRevert(access, applied, finalHead, Map.copyOf(planned), packageItems));
            if (!plan.applied().equals(applied) || !plan.expectedCurrent().equals(finalHead)
                    || planned.putIfAbsent(plan.source(), plan) != null) throw failure("CONTRIBUTOR_MISMATCH");
        }
        var plans = List.copyOf(planned.values());
        if (plans.stream().anyMatch(item -> !item.findings().isEmpty()))
            return savePreview(access, original.installationId(), Operation.REVERT, applicationId, snapshot, List.of(), plans);
        usage.requireRestorable(access, plans);
        return savePreview(access, original.installationId(), Operation.REVERT, applicationId, snapshot, List.of(), revertPlanner.order(plans));
    }

    private Preview savePreview(ReleaseAccess access, Long installationId, Operation operation, Long original,
            InstallationSnapshot snapshot, List<ItemPlan> items, List<RevertItemPlan> reverts) {
        var impacts = runtimeImpacts(access, items, reverts);
        Long id = ids.getAsLong(); var expires = clock.instant().plusSeconds(600);
        var versions = routes.versions(access, snapshot.roots());
        var facts = new LinkedHashMap<String, Object>();
        facts.put("schemaVersion", 2); facts.put("id", id); facts.put("appId", access.appId());
        facts.put("operationTenantId", access.operationTenantId()); facts.put("actorId", access.actor().id());
        facts.put("installationId", installationId); facts.put("operation", operation); facts.put("revertsApplicationId", original);
        facts.put("installationDigest", snapshot.digest()); facts.put("items", items); facts.put("reverts", reverts); facts.put("runtimeImpacts", impacts);
        facts.put("expiresAt", expires); facts.put("routes", versions); facts.put("contracts", contracts(items, reverts));
        var preview = new Preview(2, id, installationId, operation, original, digest.of(facts), expires, items, reverts, versions, impacts);
        transactions.executeWithoutResult(status -> {
            access.requireExecutionFence().requireCurrent(true);
            requireInstallation(access, installationId);
            repository.insertPreview(access, new MetadataApplicationRepository.StoredPreview(preview, snapshot.digest(),
                    contracts(items, reverts), access.actor().id()));
        });
        return preview;
    }

    private List<MetadataApplicationModels.RuntimeImpactItem> runtimeImpacts(ReleaseAccess access, List<ItemPlan> items, List<RevertItemPlan> reverts) {
        return runtimeImpacts(access, items, reverts, false);
    }

    private List<MetadataApplicationModels.RuntimeImpactItem> runtimeImpacts(ReleaseAccess access, List<ItemPlan> items, List<RevertItemPlan> reverts, boolean locked) {
        var impacts = new ArrayList<MetadataApplicationModels.RuntimeImpactItem>();
        var packagePlans = reverts.stream().collect(Collectors.toUnmodifiableMap(RevertItemPlan::source, item -> item));
        var preceding = new LinkedHashMap<ResourceKey, RuntimeImpact>();
        for (var item : items) {
            var impact = runtimeImpactFact(access, () -> contributor(item).runtimeImpact(access, item), locked);
            if (item.action().preservesHead()) impact = foldPreservedImpact(impact, preceding.get(item.key()));
            if (!impact.available()) impact = RuntimeImpact.unavailable();
            impacts.add(new MetadataApplicationModels.RuntimeImpactItem(item.source(), impact));
            if (!item.action().preservesHead()) preceding.put(item.key(), impact);
        }
        for (var item : reverts) {
            var impact = runtimeImpactFact(access, () -> contributor(item.applied().plan()).restoreRuntimeImpact(access, item, packagePlans), locked);
            if (item.applied().plan().action().preservesHead()) impact = foldPreservedImpact(impact, preceding.get(item.key()));
            if (!item.applied().plan().action().preservesHead()) preceding.put(item.key(), impact);
            impacts.add(new MetadataApplicationModels.RuntimeImpactItem(item.source(), impact.available() ? impact : RuntimeImpact.unavailable()));
        }
        return List.copyOf(impacts);
    }

    private static RuntimeImpact runtimeImpactFact(ReleaseAccess access, Supplier<RuntimeImpact> fact, boolean locked) {
        if (!locked) return access.requireExecutionFence().probe(fact);
        access.requireExecutionFence().requireCurrent(true);
        return fact.get();
    }

    private static RuntimeImpact foldPreservedImpact(RuntimeImpact impact, RuntimeImpact prior) {
        if (prior == null || impact.status() != RuntimeImpact.Status.KNOWN) return impact;
        if (!prior.available() || prior.status() != RuntimeImpact.Status.KNOWN) return RuntimeImpact.unavailable();
        return new RuntimeImpact(RuntimeImpact.Status.KNOWN, impact.effects().stream().map(effect -> {
            if (effect.field() == RuntimeImpact.Field.AGENT_ALIASES) return effect;
            var value = prior.effects().stream().filter(previous -> previous.field() == effect.field()).findFirst()
                    .orElseThrow(() -> failure("RUNTIME_IMPACT_CHANGED")).proposed();
            return new RuntimeImpact.Effect(effect.field(), value, value);
        }).toList());
    }

    public Receipt apply(ReleaseAccess access, Long installationId, Confirm command) { return confirm(access, installationId, Operation.APPLY, command); }
    public Receipt revert(ReleaseAccess access, Long applicationId, Confirm command) { return confirm(access, applicationId, Operation.REVERT, command); }

    private Receipt confirm(ReleaseAccess original, Long targetId, Operation operation, Confirm command) {
        var access = liveAccess(original, operation == Operation.APPLY ? MetadataApplicationPermissions.APPLY : MetadataApplicationPermissions.REVERT);
        requireOutsideTransaction(); MetadataApplicationPermissions.require(access,
                operation == Operation.APPLY ? MetadataApplicationPermissions.APPLY : MetadataApplicationPermissions.REVERT);
        String requestDigest = digest.request(operation, targetId, command);
        var existing = committed(access, command.idempotencyKey(), requestDigest);
        if (existing.isPresent()) return existing.get();
        var stored = repository.findPreview(access, command.previewId()).orElseThrow(() -> failure("PREVIEW_NOT_FOUND"));
        var preview = stored.preview();
        requireInstallation(access, preview.installationId());
        if (!Objects.equals(stored.requestedBy(), access.actor().id()) || !preview.digest().equals(command.digest())
                || preview.operation() != operation || !Objects.equals(targetId,
                operation == Operation.APPLY ? preview.installationId() : preview.revertsApplicationId())) throw failure("PREVIEW_MISMATCH");
        if (!clock.instant().isBefore(preview.expiresAt())) throw failure("PREVIEW_EXPIRED");
        if (!stored.contributorContracts().equals(contracts(preview.items(), preview.reverts()))) throw failure("CONTRACT_CHANGED");
        if (preview.items().stream().anyMatch(item -> item.action() == Action.BLOCKED)
                || preview.reverts().stream().anyMatch(item -> !item.findings().isEmpty())) throw failure("BLOCKED");
        var replacements = preview.items().stream().filter(item -> item.action() == Action.REPLACE).map(ItemPlan::key).collect(Collectors.toSet());
        if (operation == Operation.APPLY && !command.confirmedReplacements().equals(replacements)) throw failure("REPLACEMENT_CONFIRMATION_REQUIRED");
        for (var item : preview.items()) { contributor(item).authorize(access);
            access.requireExecutionFence().probe(() -> contributor(item).revalidate(access, preview.installationId(), item)); }
        var packagePlans = preview.reverts().stream().collect(Collectors.toUnmodifiableMap(RevertItemPlan::source, item -> item));
        for (var item : preview.reverts()) { contributor(item.applied().plan()).authorize(access);
            access.requireExecutionFence().probe(() -> contributor(item.applied().plan()).revalidateRevert(access, preview.installationId(), item, packagePlans)); }
        if (preview.runtimeImpacts().stream().anyMatch(value -> !value.impact().available()))
            throw failure("RUNTIME_IMPACT_UNAVAILABLE");
        if (!runtimeImpacts(access, preview.items(), preview.reverts()).equals(preview.runtimeImpacts()))
            throw failure("RUNTIME_IMPACT_CHANGED");
        return transactions.execute(status -> {
            access.requireExecutionFence().requireCurrent(true);
            repository.lockRequest(access, command.idempotencyKey());
            var previous = committed(access, command.idempotencyKey(), requestDigest); if (previous.isPresent()) return previous.get();
            if (!clock.instant().isBefore(preview.expiresAt())) throw failure("PREVIEW_EXPIRED");
            repository.lockInstallation(access, preview.installationId());
            var current = snapshot(access, preview.installationId(), operation == Operation.APPLY);
            if (!stored.installationDigest().equals(current.digest())) throw failure("INSTALLATION_CHANGED");
            var lockItems = operation == Operation.APPLY ? preview.items() : preview.reverts().stream().map(item -> item.applied().plan()).toList();
            lockItems.stream().map(ItemPlan::key).distinct().sorted(ResourceKey.ORDER)
                    .forEach(key -> repository.lockResource(access,key));
            lockItems.stream().sorted(Comparator.comparingInt((ItemPlan item) -> contributor(item).lockOrder()).thenComparing(ItemPlan::key, ResourceKey.ORDER))
                    .forEach(item -> {
                        TargetHead actual = operation == Operation.APPLY ? contributor(item).lockHead(access, item)
                                : contributor(item).lockRevertHead(access, preview.reverts().stream().filter(revert -> revert.source().equals(item.source())).findFirst().orElseThrow());
                        TargetHead expected = operation == Operation.APPLY ? item.expectedHead()
                                : preview.reverts().stream().filter(revert -> revert.source().equals(item.source())).findFirst().orElseThrow().expectedCurrent();
                        if (!actual.equals(expected)) throw failure("HEAD_CHANGED");
                    });
            if (!runtimeImpacts(access, preview.items(), preview.reverts(), true).equals(preview.runtimeImpacts()))
                throw failure("RUNTIME_IMPACT_CHANGED");
            routes.lockRoots(access, current.roots(), preview.routeVersions());
            if (operation == Operation.REVERT) { original(access, targetId); usage.requireRestorable(access, preview.reverts()); }
            var applied = operation == Operation.APPLY ? publish(access, preview) : restore(access, preview);
            Long receiptId = ids.getAsLong();
            var receipt = new Receipt(2, receiptId, preview.installationId(), operation, preview.revertsApplicationId(), requestDigest,
                    applied, clock.instant(), access.actor().id(), command.reason());
            repository.insertReceipt(access, new MetadataApplicationRepository.StoredReceipt(receipt, command.idempotencyKey(), access.actor().id(), preview.id(), command.reason()));
            routes.nativeCurrent(access, preview.routeVersions(), receiptId);
            return receipt;
        });

    }

    private ReleaseAccess liveAccess(ReleaseAccess original, String permission) {
        MetadataApplicationPermissions.require(original, permission);
        authorization.requireCurrent(original, permission);
        return original.withExecutionFence(lock -> authorization.requireCurrent(original, permission));
    }

    private List<AppliedItem> publish(ReleaseAccess access, Preview preview) {
        requireFinalChoices(preview.items(), Map.of());
        Map<ArtifactRef, NativeVersion> versions = new LinkedHashMap<>(); List<AppliedItem> results = new ArrayList<>();
        Map<ResourceKey,TargetHead> observedHeads = new LinkedHashMap<>();
        for (var item : preview.items()) {
            access.requireExecutionFence().requireCurrent(true);
            var observedHead = observedHeads.getOrDefault(item.key(),item.expectedHead());
            var result = contributor(item).apply(access, preview.installationId(), item, observedHead, Map.copyOf(versions));
            if (!item.equals(result.plan()) || !observedHead.equals(result.before())
                    || !Objects.equals(item.bindingDigest(), result.nativeVersion().bindingDigest())
                    || (item.action().reusesVersion() && (!result.before().equals(result.after())
                        || !matchesReusedVersion(item, result.nativeVersion(), observedHead)))
                    || (item.action().preservesHead() && !sameState(result.before(), result.after()))
                    || (!item.action().preservesHead() && result.before().equals(result.after()))) throw failure("RESULT_MISMATCH");
            if (versions.putIfAbsent(item.source(), result.nativeVersion()) != null) throw failure("SOURCE_CONFLICT");
            observedHeads.put(item.key(),result.after());
            results.add(result);
        }
        requireFinalChoices(preview.items(), versions);
        validateFinalState(access, preview, results, versions);
        return List.copyOf(results);
    }

    private static boolean matchesReusedVersion(ItemPlan item, NativeVersion actual, TargetHead observedHead) {
        var planned = item.reusedVersion();
        if (planned.equals(actual)) return true;
        // An earlier owned publication in this transaction can archive a version selected for PINNED reuse.
        // Keep the genuine resulting revision; all immutable identity, content and binding facts remain exact.
        if (item.action() != Action.REUSE_PINNED || item.expectedHead().equals(observedHead)
                || !planned.revision().getClass().equals(actual.revision().getClass())) return false;
        if (planned.revision() instanceof io.saasforge.metadata.installation.NativeMetadataRevision.Counter before
                && actual.revision() instanceof io.saasforge.metadata.installation.NativeMetadataRevision.Counter after
                && after.value() <= before.value()) return false;
        return planned.source().equals(actual.source()) && planned.key().equals(actual.key())
                && planned.resourceId().equals(actual.resourceId()) && Objects.equals(planned.versionId(), actual.versionId())
                && planned.contentDigest().equals(actual.contentDigest())
                && planned.dependenciesDigest().equals(actual.dependenciesDigest())
                && Objects.equals(planned.bindingDigest(), actual.bindingDigest());
    }

    private List<AppliedItem> restore(ReleaseAccess access, Preview preview) {
        Map<ArtifactRef, NativeVersion> versions = new LinkedHashMap<>(); List<AppliedItem> results = new ArrayList<>();
        Map<ResourceKey, TargetHead> observedHeads = new LinkedHashMap<>();
        for (var item : revertPlanner.order(preview.reverts())) {
            access.requireExecutionFence().requireCurrent(true);
            var observed = observedHeads.getOrDefault(item.key(), item.expectedCurrent());
            var result = contributor(item.applied().plan()).revert(access, preview.installationId(), item, observed, Map.copyOf(versions));
            var restoreTarget = item.applied().plan().action().preservesHead() ? observed : item.restoreTarget();
            if (!result.plan().equals(item.applied().plan()) || !result.before().equals(observed)
                    || !sameState(result.after(), restoreTarget)) throw failure("RESTORE_MISMATCH");
            observedHeads.put(item.key(), result.after());
            if (versions.putIfAbsent(item.source(), result.nativeVersion()) != null) throw failure("SOURCE_CONFLICT"); results.add(result);
        }
        validateFinalState(access, preview, results, versions);
        return List.copyOf(results);
    }

    private void validateFinalState(ReleaseAccess access, Preview preview, List<AppliedItem> applied, Map<ArtifactRef, NativeVersion> versions) {
        Map<ResourceKey, TargetHead> heads = new LinkedHashMap<>();
        var plans = applied.stream().collect(Collectors.toMap(item -> item.plan().source(), AppliedItem::plan));
        plans.values().forEach(plan -> { var actual = contributor(plan).inspectHead(access, plan);
            if (!plan.key().equals(actual.key())) throw failure("HEAD_OWNER_MISMATCH"); heads.put(plan.key(), actual); });
        var reverts = preview.reverts().stream().collect(Collectors.toMap(RevertItemPlan::source, item -> item));
        var view = new ApplicationView(preview.operation(), preview.operation() == Operation.APPLY ? plans : Map.of(), reverts, versions, heads);
        plans.values().stream().map(plan -> plan.key().resourceType()).distinct().forEach(type -> {
            var report = Objects.requireNonNull(registry.require(type).validateFinalState(access, view));
            if (!report.valid()) throw failure("FINAL_STATE_INVALID");
        });
    }

    private void requireFinalChoices(List<ItemPlan> plans, Map<ArtifactRef, NativeVersion> actual) {
        var choices = plans.stream().map(plan -> { var nativeVersion = actual.get(plan.source());
            Long versionId = nativeVersion != null ? nativeVersion.versionId() : plan.reusedVersion() != null ? plan.reusedVersion().versionId() : null;
            return new MetadataFinalStateValidator.Selection(plan.source(), plan.key(), plan.action().pinned()
                    ? MetadataFinalStateValidator.SelectionMode.PINNED : MetadataFinalStateValidator.SelectionMode.CURRENT, versionId, plan.semanticDigest()); }).toList();
        var requirements = plans.stream().flatMap(plan -> plan.currentHeadDependencies().stream().map(dependency ->
                new MetadataFinalStateValidator.CurrentDependency(plan.source(), dependency))).toList();
        if (!finalState.validate(choices, requirements).valid()) throw failure("FINAL_STATE_INVALID");
    }

    private boolean sameState(TargetHead actual, TargetHead expected) {
        if (actual instanceof ExistingHead a && expected instanceof ExistingHead b)
            return a.key().equals(b.key()) && a.resourceId().equals(b.resourceId()) && a.stateDigest().equals(b.stateDigest());
        if (actual instanceof MetadataApplicationModels.NamespaceHead a && expected instanceof MetadataApplicationModels.NamespaceHead b)
            return a.key().equals(b.key()) && a.stateDigest().equals(b.stateDigest());
        return actual.equals(expected);
    }

    public ApplicationPage<HistoryEntry> history(ReleaseAccess access, Long installationId, int pageNo, int pageSize, String key) {
        MetadataApplicationPermissions.require(access, MetadataApplicationPermissions.READ);
        if (pageSize == 0) pageSize = 20;
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw failure("PAGE_INVALID"); requireInstallation(access, installationId);
        return new ApplicationPage<>(repository.history(access, installationId, (long)(pageNo-1)*pageSize, pageSize, key),
                repository.count(access, installationId, key), pageNo, pageSize);
    }
    private Optional<Receipt> committed(ReleaseAccess access, String key, String requestDigest) {
        return repository.findByKey(access, key).map(stored -> {
            requireInstallation(access, stored.receipt().installationId());
            if (!Objects.equals(stored.actorId(), access.actor().id()) || !stored.receipt().requestDigest().equals(requestDigest)) throw failure("IDEMPOTENCY_CONFLICT");
            return stored.receipt(); });
    }
    private Receipt original(ReleaseAccess access, Long applicationId) {
        var receipt = repository.findReceipt(access, applicationId).orElseThrow(() -> failure("NOT_FOUND")).receipt();
        requireInstallation(access, receipt.installationId());
        if (receipt.operation() != Operation.APPLY || repository.hasRevert(access, applicationId)) throw failure("ALREADY_REVERTED");
        if (repository.hasLaterApplication(access, applicationId)) throw failure("SUPERSEDED"); return receipt;
    }

    private InstallationSnapshot snapshot(ReleaseAccess access, Long installationId, boolean requireCurrentPreparation) {
        var installation = requireInstallation(access, installationId);
        if (installation.state() != InstallationState.READY) throw failure("INSTALLATION_NOT_READY");
        var bundle = installations.loadBundle(access.appId(), installation.bundleId());
        if (bundle.schemaVersion() != 2) throw failure("METADATA_APPLICATION_SCHEMA_UNSUPPORTED");
        Map<ArtifactRef,List<ArtifactRef>> graph = new LinkedHashMap<>();
        for (PortableArtifact artifact : bundle.artifacts()) if (graph.putIfAbsent(artifact.ref(),artifact.dependencies()) != null) throw failure("SOURCE_CONFLICT");
        var ordered = new ReleaseDependencyGraph().layers(graph).stream().flatMap(List::stream).toList();
        if (ordered.isEmpty() || !graph.keySet().containsAll(bundle.roots())) throw failure("ARTIFACT_MISSING");
        var installed = new LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.model.InstalledArtifact>();
        installations.findInstalled(access.appId(),installationId).forEach(mapping -> { if (installed.putIfAbsent(mapping.source(),mapping) != null) throw failure("SOURCE_CONFLICT"); });
        if (!installed.keySet().equals(graph.keySet())) throw failure("ARTIFACT_CONFLICT");
        var scope = new InstallationMaterialRepository.Scope(access.appId(),access.operationTenantId(),installationId,installation.planRevision());
        List<PreparedArtifact> prepared = ordered.stream().map(source -> {
            var mapping = installed.get(source); var current = materials.prepared(scope,mapping.preparation().materialId()).orElseThrow(() -> failure("PREPARATION_MISSING"));
            if (!current.reference().equals(mapping.preparation()) || (requireCurrentPreparation && current.state(clock.instant()) != io.saasforge.metadatarelease.core.model.PreparationState.READY))
                throw failure("PREPARATION_NOT_READY");
            if (!current.material().artifact().dependencies().equals(graph.get(source))) throw failure("DEPENDENCY_CHANGED"); return current;
        }).toList();
        var bySource = prepared.stream().collect(Collectors.toMap(value -> value.reference().source(),value -> value));
        prepared.forEach(value -> value.material().dependencies().forEach((source,reference) -> {
            if (!reference.equals(bySource.get(source).reference())) throw failure("DEPENDENCY_CHANGED"); }));
        var roots = bundle.roots().stream().map(source -> key(bySource.get(source).reference())).toList();
        return new InstallationSnapshot(prepared,roots,digest.of(Map.of("installation",installation,"bundleDigest",bundle.bundleDigest(),
                "prepared",prepared.stream().map(PreparedArtifact::reference).toList())));
    }
    private ReleaseInstallationRepository.InstallationRecord requireInstallation(ReleaseAccess access,Long id) {
        var record = installations.findInstallation(access.appId(),id).orElseThrow(() -> failure("INSTALLATION_NOT_FOUND")); record.requireScope(access); return record;
    }
    private Map<String,String> contracts(List<ItemPlan> items,List<RevertItemPlan> reverts) {
        var result = new LinkedHashMap<String,String>(); items.forEach(item -> result.put(item.key().resourceType(),contributor(item).contractVersion()));
        reverts.forEach(item -> result.put(item.key().resourceType(),contributor(item.applied().plan()).contractVersion())); return Map.copyOf(result);
    }
    private MetadataApplicationContributor contributor(ItemPlan item) { return registry.require(item.key().resourceType()); }
    private static ResourceKey key(PreparedArtifact.Reference reference) { return new ResourceKey(reference.source().key().resourceType(),reference.owner(),reference.source().key().resourceCode()); }
    private record InstallationSnapshot(List<PreparedArtifact> ordered,List<ResourceKey> roots,String digest) { }
    private static void requireOutsideTransaction() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw failure("PROBE_IN_TRANSACTION"); }
    private static io.saasforge.error.ApplicationException failure(String code) {
        return new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,"METADATA_APPLICATION_"+code,"METADATA_APPLICATION_"+code);
    }
}
