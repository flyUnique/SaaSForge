package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import java.time.Clock;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ReleaseInstallationService {

    public static final String READY_EVENT_TYPE = "metadata.release.installation.ready";

    private final Map<String, MetadataContributor> contributors;
    private final ReleaseInstallationRepository installations;
    private final ReleasePreflightService preflight;
    private final PortableArtifactJson json;
    private final TransactionOperations transactions;
    private final EventPublisher events;
    private final InstallationPreparationCoordinator preparation;
    private final InstallationMaterialRepository materials;
    private final PreparationExecutionPort executionPort;
    private final Clock clock;

    public ReleaseInstallationService(
            Collection<? extends MetadataContributor> contributors,
            ReleaseInstallationRepository installations,
            EnvironmentBindingRepository bindings,
            PortableArtifactJson json,
            TransactionOperations transactions,
            EventPublisher events,
            ReleaseBundleService bundleService,
            InstallationPreparationCoordinator preparation,
            InstallationMaterialRepository materials,
            PreparationExecutionPort executionPort,
            Clock clock,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        Objects.requireNonNull(contributors, "contributors");
        Map<String, MetadataContributor> indexed = new LinkedHashMap<>();
        contributors.forEach(contributor -> {
            if (indexed.putIfAbsent(contributor.resourceType(), contributor) != null) {
                throw new IllegalArgumentException("DUPLICATE_METADATA_CONTRIBUTOR");
            }
        });
        this.contributors = Map.copyOf(indexed);
        this.installations = Objects.requireNonNull(installations, "installations");
        this.json = Objects.requireNonNull(json, "json");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.preflight = new ReleasePreflightService(
                contributors, installations, bindings, json, transactions, bundleService, authorization);
        this.events = Objects.requireNonNull(events, "events");
        this.preparation = Objects.requireNonNull(preparation,"preparation");
        this.materials = Objects.requireNonNull(materials,"materials");
        this.executionPort = Objects.requireNonNull(executionPort,"executionPort");
        this.clock = Objects.requireNonNull(clock,"clock");
    }

    public InstallationState installNext(ReleaseAccess access, Long installationId, long expectedPlanRevision,
            Long jobId, int jobAttempt) {
        requireAccess(access,installationId,expectedPlanRevision,jobId);
        var execution = new PreparationExecutionPort.Execution(access,installationId,expectedPlanRevision,jobId,jobAttempt);
        executionPort.requireCurrent(execution,false);
        var installation = requireInstallation(access,installationId);
        requirePlanRevision(installation,expectedPlanRevision);
        if (installation.state() == InstallationState.READY) return InstallationState.READY;
        requireInstallable(installation,expectedPlanRevision);
        var snapshot = installations.findPreflight(access.appId(),installationId,expectedPlanRevision)
                .orElseThrow(() -> new IllegalStateException("METADATA_RELEASE_PREFLIGHT_REQUIRED"));
        var guarded = access.withExecutionFence(
                NativeExecutionFence.identified(execution.reference(), lock -> {
                    executionPort.requireCurrent(execution, lock);
                    var current = requireInstallation(access, installationId);
                    requireInstallable(current, expectedPlanRevision);
                    if (!current.bindingSetDigest().equals(snapshot.bindingSetDigest()))
                        throw new IllegalStateException("METADATA_RELEASE_PREPARATION_BINDINGS_CHANGED");
                }));
        var inspection = preflight.inspect(guarded,installation,expectedPlanRevision);
        requireUnchanged(snapshot,inspection.snapshot());
        var step = installations.findNextReadyStep(access.appId(),installationId,expectedPlanRevision).orElse(null);
        if (step == null) return finishPrepared(execution,snapshot,inspection);
        var scope = new InstallScope(access,installationId,expectedPlanRevision,
                new ReleaseActor(PrincipalType.SYSTEM,null,execution.reference()));
        Boolean claimed = transactions.execute(ignored -> {
            executionPort.requireCurrent(execution,true);
            var current = requireInstallation(access,installationId);
            requireInstallable(current,expectedPlanRevision);
            requireUnchanged(snapshot,installations.findPreflight(access.appId(),installationId,expectedPlanRevision).orElseThrow());
            return installations.claimStep(scope,step,jobId,jobAttempt);
        });
        if (!Boolean.TRUE.equals(claimed)) return requireInstallation(access,installationId).state();
        var claim = new ReleaseInstallationRepository.StepClaim(step.id(),step.source(),step.versionNo()+1,jobId,jobAttempt);
        try {
            // Native compilers, probes, storage and renderers execute with no driver transaction held.
            var prepared = preparation.prepare(access,installationId,expectedPlanRevision,jobId,jobAttempt,step.source());
            if (!prepared.validatedForPlanning(clock.instant())) {
                transactions.executeWithoutResult(ignored -> {
                    executionPort.requireCurrent(execution,true);
                    installations.updatePreparationState(scope,InstallationState.BLOCKED);
                });
                return InstallationState.BLOCKED;
            }
            transactions.executeWithoutResult(ignored -> {
                executionPort.requireCurrent(execution,true);
                requireInstallable(requireInstallation(access,installationId),expectedPlanRevision);
                installations.recordInstalled(scope,new InstalledArtifact(prepared.reference()),claim);
            });
        } catch (RuntimeException failure) {
            try {
                transactions.executeWithoutResult(ignored -> {
                    executionPort.requireCurrent(execution, true);
                    installations.failStep(scope, claim, "METADATA_RELEASE_PREPARATION_FAILED", "候选准备失败");
                });
            } catch (RuntimeException recordingFailure) {
                failure.addSuppressed(recordingFailure);
            }
            throw failure;
        }
        if (installations.findNextReadyStep(access.appId(),installationId,expectedPlanRevision).isPresent())
            return InstallationState.INSTALLING;
        return finishPrepared(execution,snapshot,inspection);
    }

    private InstallationState finishPrepared(PreparationExecutionPort.Execution execution,
            ReleaseInstallationRepository.PreflightSnapshot snapshot, ReleasePreflightService.Inspection inspection) {
        var access = execution.access();
        var scope = new InstallScope(access,execution.installationId(),execution.planRevision(),
                new ReleaseActor(PrincipalType.SYSTEM,null,execution.reference()));
        var mapped = installations.findInstalled(access.appId(),scope.installationId());
        if (!mapped.stream().map(InstalledArtifact::source).collect(Collectors.toSet()).equals(
                inspection.orderedArtifacts().stream().map(PortableArtifact::ref).collect(Collectors.toSet())))
            return InstallationState.INSTALLING;
        List<PreparedArtifact> prepared = inspection.orderedArtifacts().stream().map(artifact -> preparation.prepare(
                access,scope.installationId(),scope.planRevision(),execution.jobId(),execution.attempt(),artifact.ref())).toList();
        var materialScope = new InstallationMaterialRepository.Scope(access.appId(),access.operationTenantId(),scope.installationId(),scope.planRevision());
        return transactions.execute(ignored -> {
            executionPort.requireCurrent(execution,true);
            requireInstallable(requireInstallation(access,scope.installationId()),scope.planRevision());
            requireUnchanged(snapshot,installations.findPreflight(access.appId(),scope.installationId(),scope.planRevision()).orElseThrow());
            InstallationState pending = InstallationState.READY;
            for (var value : prepared) {
                var stored = materials.prepared(materialScope,value.material().id()).orElseThrow();
                if (!stored.reference().equals(value.reference())) throw new IllegalStateException("RELEASE_PREPARATION_SUBJECT_CHANGED");
                var mapping = mapped.stream().filter(item -> item.source().equals(value.material().artifact().ref())).findFirst().orElseThrow();
                if (!mapping.preparation().equals(stored.reference())) throw new IllegalStateException("RELEASE_MAPPING_REFERENCE_MISMATCH");
                var state = stored.state(clock.instant());
                if (state != PreparationState.READY) {
                    pending = switch (state) {
                        case APPROVAL_REQUIRED -> InstallationState.APPROVAL_REQUIRED;
                        case PREVIEW_REQUIRED -> InstallationState.PREVIEW_REQUIRED;
                        case BLOCKED, FAILED -> InstallationState.BLOCKED;
                        default -> InstallationState.CHECK_REQUIRED;
                    };
                    break;
                }
            }
            if (pending != InstallationState.READY) {
                installations.updatePreparationState(scope,pending);
                return pending;
            }
            String setDigest = json.digestValue(Map.of("planDigest",snapshot.planDigest(),
                    "prepared",prepared.stream().map(PreparedArtifact::reference).toList()));
            String domain = inspection.bundle().roots().stream().map(ArtifactRef::originDomain).distinct().sorted().collect(Collectors.joining(","));
            var state = installations.completeInstallation(scope,domain,setDigest);
            events.publish(new ReleaseReadyEvent(scope.installationId(),scope.planRevision(),setDigest,execution.jobId(),execution.attempt(),access.actor(),scope.executor()),
                    StandardEventContext.from(access.securityContext()).toEventContext());
            return state;
        });
    }

    public InstallationProgress progress(
            ReleaseAccess access, Long installationId, long expectedPlanRevision, Long jobId
    ) {
        requireAccess(access, installationId, expectedPlanRevision, jobId);
        var installation = requireInstallation(access, installationId);
        requirePlanRevision(installation, expectedPlanRevision);
        int total = installations.loadBundle(access.appId(), installation.bundleId()).artifacts().size();
        int completed = installations.findInstalled(access.appId(), installationId).size();
        return new InstallationProgress(installation.state(), completed, total);
    }

    public record InstallationProgress(InstallationState state, int completedResources, int totalResources) {
        public int percent() {
            if (state == InstallationState.READY) {
                return 100;
            }
            return totalResources == 0 ? 0 : (int) Math.min(99, 100L * completedResources / totalResources);
        }
    }

    private ReleaseInstallationRepository.InstallationRecord requireInstallation(
            ReleaseAccess access,
            Long installationId
    ) {
        var found = installations.findInstallation(access.appId(), installationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "METADATA_RELEASE_INSTALLATION_NOT_FOUND"));
        ReleasePreflightService.requireScope(access, found);
        return found;
    }

    private MetadataContributor contributor(String resourceType) {
        MetadataContributor contributor = contributors.get(resourceType);
        if (contributor == null) {
            throw new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE");
        }
        return contributor;
    }

    private static InstallScope installScope(
            ReleaseAccess access,
            Long installationId,
            long planRevision,
            Long jobId
    ) {
        return new InstallScope(
                access,
                installationId,
                planRevision,
                new ReleaseActor(PrincipalType.SYSTEM, null, "async-job:" + jobId));
    }

    private static void requireAccess(
            ReleaseAccess access,
            Long installationId,
            long expectedPlanRevision,
            Long jobId
    ) {
        Objects.requireNonNull(access, "access");
        if (!access.securityContext().hasPermission(ReleasePreflightService.INSTALL_PERMISSION)) {
            throw new IllegalArgumentException("METADATA_RELEASE_INSTALL_DENIED");
        }
        if (installationId == null || installationId <= 0 || expectedPlanRevision <= 0
                || jobId == null || jobId <= 0) {
            throw new IllegalArgumentException("METADATA_RELEASE_INSTALL_ARGUMENT_INVALID");
        }
    }

    private static void requireInstallable(
            ReleaseInstallationRepository.InstallationRecord installation,
            long expectedPlanRevision
    ) {
        requirePlanRevision(installation, expectedPlanRevision);
        if (installation.state() != InstallationState.READY_TO_INSTALL
                && installation.state() != InstallationState.INSTALLING
                && installation.state() != InstallationState.CHECK_REQUIRED
                && installation.state() != InstallationState.APPROVAL_REQUIRED
                && installation.state() != InstallationState.PREVIEW_REQUIRED) {
            throw new IllegalStateException("METADATA_RELEASE_INSTALLATION_NOT_INSTALLABLE");
        }
    }

    private static void requirePlanRevision(
            ReleaseInstallationRepository.InstallationRecord installation,
            long expectedPlanRevision
    ) {
        if (installation.planRevision() != expectedPlanRevision) {
            throw new IllegalStateException("METADATA_RELEASE_PLAN_REVISION_CONFLICT");
        }
    }

    private static void requireUnchanged(
            ReleaseInstallationRepository.PreflightSnapshot expected,
            ReleaseInstallationRepository.PreflightSnapshot actual
    ) {
        if (!expected.planDigest().equals(actual.planDigest())
                || !expected.bundleDigest().equals(actual.bundleDigest())
                || !expected.bindingSetDigest().equals(actual.bindingSetDigest())
                || !expected.capabilityDigest().equals(actual.capabilityDigest())
                || !expected.sourceMappingDigest().equals(actual.sourceMappingDigest())
                || !expected.targetBaselineDigest().equals(actual.targetBaselineDigest())
                || !expected.topologyDigest().equals(actual.topologyDigest())
                || !expected.evidenceDigests().equals(actual.evidenceDigests())
                || !actual.validationReport().valid()) {
            throw new IllegalStateException("METADATA_RELEASE_PREFLIGHT_DRIFT");
        }
    }

    private record ReleaseReadyEvent(
            Long installationId,
            long planRevision,
            String setDigest,
            Long jobId, int attempt, ReleaseActor requestedBy, ReleaseActor executedBy
    ) implements DomainEvent {
        @Override
        public String eventType() {
            return READY_EVENT_TYPE;
        }

        @Override
        public String aggregateType() {
            return "METADATA_RELEASE_INSTALLATION";
        }

        @Override
        public String aggregateId() {
            return installationId.toString();
        }

        @Override
        public Map<String, Object> payload() {
            return Map.of(
                    "installationId", installationId.toString(),
                    "planRevision", planRevision,
                    "setDigest", setDigest,
                    "jobId", jobId.toString(), "attempt", attempt, "requestedBy", requestedBy, "executedBy", executedBy);
        }
    }
}
