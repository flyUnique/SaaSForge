package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.json.BindingValueJson;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class EnvironmentBindingService {

    public static final String READ_PERMISSION = "metadata-release:binding:read";
    public static final String BIND_PERMISSION = "metadata-release:binding:write";

    private final EnvironmentBindingRepository repository;
    private final Clock clock;
    private final EnvironmentBindingRegistry registry;
    private final InstallationOwnerResolver owners;
    private final TransactionTemplate transactions;
    private final io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization;

    public EnvironmentBindingService(
            EnvironmentBindingRepository repository,
            Clock clock,
            EnvironmentBindingRegistry registry,
            InstallationOwnerResolver owners,
            PlatformTransactionManager transactionManager,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.owners = Objects.requireNonNull(owners, "owners");
        this.transactions = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    @Transactional(readOnly = true)
    public List<BindingSnapshot> bindings(ReleaseAccess access, Long installationId) {
        requireReadAccess(access);
        requirePositive(installationId, "installationId");
        requireScope(access, installationId);
        return repository.currentBindings(access.appId(), installationId);
    }

    public EnvironmentBindingResolver.BindingCandidatePage candidates(ReleaseAccess original, Long installationId,
            String logicalKey, EnvironmentBindingResolver.CandidateQuery query) {
        var access = authorization.admit(original, READ_PERMISSION);
        requireReadAccess(access);
        ResolutionPlan plan = resolutionPlan(access, installationId, logicalKey, READ_PERMISSION);
        var page = access.requireExecutionFence().probe(() -> registry.candidates(plan.scopes().getFirst(), plan.requirements().getFirst(), query));
        var compatible = page.items().stream().filter(candidate -> {
            try {
                return candidateTarget(plan, candidate.value()) != null;
            } catch (IllegalArgumentException exception) {
                return false;
            }
        }).toList();
        return new EnvironmentBindingResolver.BindingCandidatePage(compatible, page.nextOffset());
    }

    public BindingUpdate bind(ReleaseAccess original, Long installationId, String logicalKey,
            BindingValue value, long expectedRevision) {
        var access = authorization.admit(original, BIND_PERMISSION);
        requireAccess(access);
        ResolutionPlan plan = resolutionPlan(access, installationId, logicalKey, BIND_PERMISSION);
        List<EnvironmentRequirement> requirements = plan.requirements();
        Objects.requireNonNull(value, "value must not be null");
        if (expectedRevision < 0) throw new IllegalArgumentException("expectedRevision must not be negative");
        ResolvedBinding target = candidateTarget(plan, value);
        String bindingDigest = new PortableArtifactJson().digestValue(java.util.Map.of(
                "logicalKey", logicalKey, "value", new BindingValueJson().view(value),
                "targetConfigRevision", target.targetConfigRevision(), "targetEvidenceDigest", target.targetEvidenceDigest(),
                "owners", plan.scopes().stream().map(BindingScope::owner).toList(),
                "contracts", requirements.stream().map(EnvironmentRequirement::contractDigest).sorted().toList()));
        return Objects.requireNonNull(transactions.execute(status -> {
            access.requireExecutionFence().requireCurrent(true);
            return persist(access, installationId, logicalKey, target, bindingDigest, expectedRevision, plan.bindingSetDigest());
        }));
    }

    private ResolvedBinding candidateTarget(ResolutionPlan plan, BindingValue value) {
        ResolvedBinding target = null;
        for (BindingScope scope : plan.scopes()) {
            for (EnvironmentRequirement requirement : plan.requirements()) {
                var resolved = scope.access().requireExecutionFence().probe(() -> registry.resolve(scope, requirement, value));
                if (target != null && !target.equals(resolved)) throw new IllegalArgumentException("ENVIRONMENT_BINDING_CONTRACT_CONFLICT");
                target = resolved;
            }
        }
        return Objects.requireNonNull(target, "target");
    }

    private ResolutionPlan resolutionPlan(ReleaseAccess access, Long installationId, String logicalKey, String permission) {
        var requirements = requirements(access, installationId, logicalKey);
        List<BindingSnapshot> current = transactions.execute(status -> repository.currentBindings(access.appId(), installationId));
        var snapshots = Objects.requireNonNull(current).stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                BindingSnapshot::logicalKey, java.util.function.Function.identity()));
        var usages = repository.requirementOwners(access.appId(), installationId, logicalKey);
        if (usages.isEmpty()) throw new IllegalArgumentException("ENVIRONMENT_BINDING_REQUIREMENT_OWNER_MISSING");
        var scopes = usages.stream().map(usage -> {
            if (usage.requirements().stream().noneMatch(requirements::contains))
                throw new IllegalArgumentException("ENVIRONMENT_BINDING_REQUIREMENT_OWNER_MISMATCH");
            NativeMetadataOwner owner = requirements.getFirst().kind().equals("TENANT")
                    ? new NativeMetadataOwner(MetadataScope.APP, access.appId(), null)
                    : owners.resolve(access, usage.source(), usage.requirements(), snapshots, permission);
            return new BindingScope(access, owner, permission);
        }).distinct().toList();
        return new ResolutionPlan(requirements, scopes, bindingSetDigest(current));
    }

    private record ResolutionPlan(List<EnvironmentRequirement> requirements, List<BindingScope> scopes, String bindingSetDigest) { }

    private List<EnvironmentRequirement> requirements(ReleaseAccess access, Long installationId, String logicalKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("ENVIRONMENT_BINDING_EXTERNAL_CHECK_IN_TRANSACTION");
        requirePositive(installationId, "installationId");
        requireText(logicalKey, "logicalKey");
        requireScope(access, installationId);
        List<EnvironmentRequirement> requirements = List.copyOf(repository.requirements(access.appId(), installationId, logicalKey));
        if (requirements.isEmpty()) throw new IllegalArgumentException("ENVIRONMENT_BINDING_REQUIREMENT_NOT_FOUND");
        if (requirements.stream().anyMatch(requirement -> !logicalKey.equals(requirement.logicalKey())))
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_REQUIREMENT_MISMATCH");
        if (requirements.stream().map(EnvironmentRequirement::kind).distinct().count() != 1)
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_CONTRACT_CONFLICT");
        return requirements;
    }

    private BindingUpdate persist(ReleaseAccess access, Long installationId, String logicalKey,
            ResolvedBinding target, String digest, long expectedRevision, String resolutionBindingSetDigest) {
        EnvironmentBindingRepository.InstallationBindingState installation = repository.lockInstallation(access.appId(), installationId);
        requireScope(access, installationId);
        List<BindingSnapshot> existingBindings = repository.currentBindings(access.appId(), installationId);
        if (!bindingSetDigest(existingBindings).equals(resolutionBindingSetDigest))
            throw new IllegalStateException("ENVIRONMENT_BINDING_RESOLUTION_CHANGED");
        long actualRevision = existingBindings.stream().filter(binding -> binding.logicalKey().equals(logicalKey))
                .mapToLong(BindingSnapshot::revision).findFirst().orElse(0L);
        if (actualRevision != expectedRevision) throw new IllegalStateException("ENVIRONMENT_BINDING_REVISION_CONFLICT");
        String bindingSetDigest = bindingSetDigest(existingBindings, logicalKey, digest);
        String contentDigest = digest(installation.bundleDigest(), bindingSetDigest);
        boolean newVariant = installation.state() == InstallationState.INSTALLING
                || installation.state() == InstallationState.READY || installation.hasSuccessfulSteps();
        Long targetInstallationId = newVariant ? repository.createVariant(access, installationId, bindingSetDigest,
                contentDigest, existingBindings, clock.instant()) : installationId;
        BindingSnapshot binding = repository.append(access, targetInstallationId, logicalKey, target, digest,
                bindingSetDigest, contentDigest, expectedRevision, clock.instant());
        return new BindingUpdate(binding, targetInstallationId, newVariant);
    }

    private void requireScope(ReleaseAccess access, Long installationId) {
        if (!repository.operationTenantId(access.appId(), installationId).filter(access.operationTenantId()::equals).isPresent())
            throw new IllegalArgumentException("METADATA_RELEASE_BINDING_SCOPE_DENIED");
    }

    private static void requireAccess(ReleaseAccess access) {
        Objects.requireNonNull(access, "access must not be null");
        if (access.actor().type() != io.saasforge.security.PrincipalType.SYS_USER
                || !access.securityContext().hasPermission(BIND_PERMISSION)) {
            throw new IllegalArgumentException("METADATA_RELEASE_BINDING_DENIED");
        }
    }

    private static void requireReadAccess(ReleaseAccess access) {
        Objects.requireNonNull(access, "access must not be null");
        if (access.actor().type() != io.saasforge.security.PrincipalType.SYS_USER
                || !access.securityContext().hasPermission(READ_PERMISSION)) {
            throw new IllegalArgumentException("METADATA_RELEASE_BINDING_READ_DENIED");
        }
    }

    private static String bindingSetDigest(
            List<BindingSnapshot> existing,
            String logicalKey,
            String replacementDigest
    ) {
        List<String> values = new ArrayList<>();
        existing.stream()
                .filter(binding -> !binding.logicalKey().equals(logicalKey))
                .map(binding -> binding.logicalKey() + "=" + binding.bindingDigest())
                .forEach(values::add);
        values.add(logicalKey + "=" + replacementDigest);
        values.sort(Comparator.naturalOrder());
        return digest(values.toArray(String[]::new));
    }

    public static String bindingSetDigest(List<BindingSnapshot> bindings) {
        Objects.requireNonNull(bindings, "bindings must not be null");
        List<String> values = bindings.stream()
                .sorted(Comparator.comparing(BindingSnapshot::logicalKey))
                .map(binding -> binding.logicalKey() + "=" + binding.bindingDigest())
                .toList();
        return digest(values.toArray(String[]::new));
    }

    private static String digest(String... values) {
        return io.saasforge.common.crypto.Sha256Digests.framed(values);
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must be non-blank and trimmed");
        }
    }

    public record BindingUpdate(
            BindingSnapshot binding,
            Long installationId,
            boolean newVariant
    ) {
        public BindingUpdate {
            Objects.requireNonNull(binding, "binding must not be null");
            requirePositive(installationId, "installationId");
        }
    }
}
