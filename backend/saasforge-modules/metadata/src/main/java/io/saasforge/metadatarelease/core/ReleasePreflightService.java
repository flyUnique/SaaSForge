package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ReleasePreflightService {

    public static final String INSTALL_PERMISSION = "metadata-release:installation:install";
    public static final String READ_PERMISSION = "metadata-release:installation:read";

    private final Map<String, MetadataContributor> contributors;
    private final ReleaseInstallationRepository installations;
    private final EnvironmentBindingRepository bindings;
    private final PortableArtifactJson json;
    private final ReleaseDependencyGraph dependencyGraph;
    private final TransactionOperations transactions;
    private final ReleaseBundleService bundleService;
    private final io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization;

    public ReleasePreflightService(
            Collection<? extends MetadataContributor> contributors,
            ReleaseInstallationRepository installations,
            EnvironmentBindingRepository bindings,
            PortableArtifactJson json,
            TransactionOperations transactions,
            ReleaseBundleService bundleService,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        this.authorization = Objects.requireNonNull(authorization);
        this.contributors = index(contributors);
        this.installations = Objects.requireNonNull(installations, "installations");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.json = Objects.requireNonNull(json, "json");
        this.dependencyGraph = new ReleaseDependencyGraph();
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.bundleService = Objects.requireNonNull(bundleService,"bundleService");
    }

    public PreflightResult preflight(ReleaseAccess original, Long installationId) {
        var access = authorization.admit(original, INSTALL_PERMISSION);
        requireAccess(access);
        ReleaseInstallationRepository.InstallationRecord installation = requiredInstallation(
                access, installationId);
        if (installation.state() == InstallationState.INSTALLING
                || installation.state() == InstallationState.READY) {
            throw new IllegalStateException("METADATA_RELEASE_INSTALLATION_IMMUTABLE");
        }
        long nextRevision = installation.planRevision() + 1;
        Inspection inspection = inspect(access, installation, nextRevision);
        transactions.executeWithoutResult(ignored -> {
            access.requireExecutionFence().requireCurrent(true);
            installations.replacePreflight(
                access,
                installationId,
                installation.versionNo(),
                inspection.snapshot(),
                inspection.orderedArtifacts().stream().map(PortableArtifact::ref).toList());
        });
        InstallationState state = state(inspection.snapshot().validationReport());
        return new PreflightResult(
                state,
                nextRevision,
                inspection.snapshot().planDigest(),
                inspection.snapshot().validationReport()
        );
    }

    Inspection inspect(
            ReleaseAccess access,
            ReleaseInstallationRepository.InstallationRecord installation,
            long planRevision
    ) {
        if (!access.appId().equals(installation.appId())) {
            throw new IllegalArgumentException("METADATA_RELEASE_APP_SCOPE_MISMATCH");
        }
        requireScope(access, installation);
        ReleaseBundle bundle = installations.loadBundle(access.appId(), installation.bundleId());
        bundleService.verify(access, bundle);
        Map<ArtifactRef, PortableArtifact> artifacts = bundle.artifacts().stream()
                .collect(Collectors.toMap(
                        PortableArtifact::ref,
                        Function.identity(),
                        (left, right) -> {
                            if (!left.equals(right)) {
                                throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
                            }
                            return left;
                        },
                        LinkedHashMap::new));
        Map<ArtifactRef, List<ArtifactRef>> graph = artifacts.values().stream()
                .collect(Collectors.toMap(
                        PortableArtifact::ref,
                        PortableArtifact::dependencies,
                        (left, right) -> left,
                        LinkedHashMap::new));
        List<List<ArtifactRef>> layers = dependencyGraph.layers(graph);
        List<PortableArtifact> ordered = layers.stream()
                .flatMap(Collection::stream)
                .map(artifacts::get)
                .toList();
        ordered.forEach(artifact -> contributor(artifact.ref().key().resourceType()));

        List<BindingSnapshot> currentBindings = transactions.execute(status ->
                bindings.currentBindings(access.appId(), installation.id()));
        if (currentBindings == null) {
            throw new IllegalStateException("METADATA_RELEASE_BINDINGS_NOT_LOADED");
        }
        Map<String, BindingSnapshot> bindingMap = currentBindings.stream()
                .collect(Collectors.toMap(
                        BindingSnapshot::logicalKey,
                        Function.identity(),
                        (left, right) -> {
                            throw new IllegalStateException("METADATA_RELEASE_BINDING_DUPLICATE");
                        },
                        LinkedHashMap::new));
        String bindingSetDigest = EnvironmentBindingService.bindingSetDigest(currentBindings);
        List<ValidationIssue> issues = new ArrayList<>();
        Set<String> requiredBindings = ordered.stream()
                .flatMap(artifact -> artifact.environmentRequirements().stream())
                .map(requirement -> requirement.logicalKey())
                .collect(Collectors.toSet());
        requiredBindings.stream().sorted()
                .filter(key -> !bindingMap.containsKey(key))
                .map(key -> new ValidationIssue(
                        "METADATA_RELEASE_BINDING_REQUIRED", key, "$.bindings." + key))
                .forEach(issues::add);
        if (!bindingSetDigest.equals(installation.bindingSetDigest())) {
            issues.add(new ValidationIssue(
                    "METADATA_RELEASE_BINDING_SET_DRIFT",
                    installation.id().toString(),
                    "$.bindingSetDigest"));
        }

        Map<ArtifactRef, String> evidenceDigests = new LinkedHashMap<>();
        InstallScope scope = new InstallScope(access, installation.id(), planRevision);
        if (issues.isEmpty()) {
            ordered.stream().filter(artifact -> artifact.dependencies().isEmpty())
                    .forEach(artifact -> {
                        var artifactBindings = artifact.environmentRequirements().stream()
                                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                                        requirement -> requirement.logicalKey(),
                                        requirement -> bindingMap.get(requirement.logicalKey())));
                        ValidationReport report = contributor(
                                artifact.ref().key().resourceType()).validate(
                                scope, new MetadataValidationInput(artifact, Map.of(), artifactBindings));
                        issues.addAll(report.issues());
                        evidenceDigests.put(artifact.ref(), report.evidenceDigest());
                    });
        }

        String topologyDigest = json.digestValue(layers);
        String capabilityDigest = json.digestValue(ordered.stream()
                .flatMap(artifact -> artifact.capabilities().stream())
                .sorted(Comparator.comparing(value -> value.kind() + "\u001f" + value.code()
                        + "\u001f" + value.contractVersion() + "\u001f" + value.contractDigest()))
                .toList());
        String sourceMappingDigest = json.digestValue(ordered.stream()
                .map(PortableArtifact::ref).toList());
        String targetBaselineDigest = json.digestValue(evidenceDigests);
        String evidenceDigest = json.digestValue(Map.of(
                "bundleDigest", bundle.bundleDigest(),
                "bindingSetDigest", bindingSetDigest,
                "capabilityDigest", capabilityDigest,
                "sourceMappingDigest", sourceMappingDigest,
                "targetBaselineDigest", targetBaselineDigest,
                "topologyDigest", topologyDigest));
        ValidationReport report = new ValidationReport(issues, evidenceDigest);
        String planDigest = json.digestValue(Map.of(
                "planRevision", planRevision,
                "contentDigest", installation.contentDigest(),
                "evidenceDigest", evidenceDigest,
                "issues", issues));
        ReleaseInstallationRepository.PreflightSnapshot snapshot =
                new ReleaseInstallationRepository.PreflightSnapshot(
                        planRevision,
                        planDigest,
                        bundle.bundleDigest(),
                        bindingSetDigest,
                        capabilityDigest,
                        sourceMappingDigest,
                        targetBaselineDigest,
                        topologyDigest,
                        Map.copyOf(evidenceDigests),
                        report);
        return new Inspection(bundle, ordered, bindingMap, snapshot);
    }

    public ReleaseInstallationRepository.InstallationRecord installation(
            ReleaseAccess access,
            Long installationId
    ) {
        requireReadAccess(access);
        return requiredInstallation(access, installationId);
    }

    public List<ReleaseInstallationRepository.InstallationRecord> installations(
            ReleaseAccess access
    ) {
        requireReadAccess(access);
        return installations.findInstallations(access.appId(), access.operationTenantId());
    }

    public InstallationPage installationPage(ReleaseAccess access, int pageNo, int pageSize) {
        requireReadAccess(access);
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("METADATA_RELEASE_PAGE_INVALID");
        }
        return new InstallationPage(installations.findInstallationPage(access.appId(), access.operationTenantId(),
                (long) (pageNo - 1) * pageSize, pageSize), installations.countInstallations(access.appId(), access.operationTenantId()));
    }

    public record InstallationPage(List<ReleaseInstallationRepository.InstallationRecord> items, long total) {
        public InstallationPage {
            items = List.copyOf(items);
        }
    }

    private ReleaseInstallationRepository.InstallationRecord requiredInstallation(
            ReleaseAccess access,
            Long installationId
    ) {
        if (installationId == null || installationId <= 0) {
            throw new IllegalArgumentException("installationId must be positive");
        }
        var found = installations.findInstallation(access.appId(), installationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "METADATA_RELEASE_INSTALLATION_NOT_FOUND"));
        requireScope(access, found);
        return found;
    }

    static void requireScope(ReleaseAccess access, ReleaseInstallationRepository.InstallationRecord installation) {
        installation.requireScope(access);
    }

    private MetadataContributor contributor(String resourceType) {
        MetadataContributor contributor = contributors.get(resourceType);
        if (contributor == null) {
            throw new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE");
        }
        return contributor;
    }

    private static Map<String, MetadataContributor> index(
            Collection<? extends MetadataContributor> contributors
    ) {
        Objects.requireNonNull(contributors, "contributors");
        Map<String, MetadataContributor> result = new LinkedHashMap<>();
        contributors.forEach(contributor -> {
            MetadataContributor previous = result.putIfAbsent(
                    contributor.resourceType(), contributor);
            if (previous != null) {
                throw new IllegalArgumentException("DUPLICATE_METADATA_CONTRIBUTOR");
            }
        });
        return Map.copyOf(result);
    }

    private static void requireAccess(ReleaseAccess access) {
        Objects.requireNonNull(access, "access");
        if (!access.securityContext().hasPermission(INSTALL_PERMISSION)) {
            throw new IllegalArgumentException("METADATA_RELEASE_INSTALL_DENIED");
        }
    }

    private static void requireReadAccess(ReleaseAccess access) {
        Objects.requireNonNull(access, "access");
        if (!access.securityContext().hasPermission(READ_PERMISSION)) {
            throw new IllegalArgumentException("METADATA_RELEASE_INSTALLATION_READ_DENIED");
        }
    }

    private static InstallationState state(ValidationReport report) {
        if (report.valid()) {
            return InstallationState.READY_TO_INSTALL;
        }
        return report.issues().stream()
                .anyMatch(issue -> issue.code().contains("BINDING"))
                ? InstallationState.BINDING_REQUIRED : InstallationState.BLOCKED;
    }

    public record PreflightResult(
            InstallationState state,
            long planRevision,
            String planDigest,
            ValidationReport validationReport
    ) {
    }

    record Inspection(
            ReleaseBundle bundle,
            List<PortableArtifact> orderedArtifacts,
            Map<String, BindingSnapshot> bindings,
            ReleaseInstallationRepository.PreflightSnapshot snapshot
    ) {
    }
}
