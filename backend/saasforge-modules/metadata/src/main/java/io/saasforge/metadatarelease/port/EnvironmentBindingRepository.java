package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface EnvironmentBindingRepository {

    Optional<Long> operationTenantId(Long appId, Long installationId);

    List<EnvironmentRequirement> requirements(Long appId, Long installationId, String logicalKey);

    List<RequirementOwner> requirementOwners(Long appId, Long installationId, String logicalKey);

    record RequirementOwner(ArtifactKey source, List<EnvironmentRequirement> requirements) {
        public RequirementOwner {
            java.util.Objects.requireNonNull(source, "source");
            requirements = List.copyOf(requirements);
        }
    }

    InstallationBindingState lockInstallation(Long appId, Long installationId);

    List<BindingSnapshot> currentBindings(Long appId, Long installationId);

    Optional<CurrentBindingAccess> findCurrentBinding(Long appId, Long bindingRevisionId);

    Long createVariant(
            ReleaseAccess access,
            Long sourceInstallationId,
            String bindingSetDigest,
            String contentDigest,
            List<BindingSnapshot> copiedBindings,
            Instant createdAt
    );

    BindingSnapshot append(
            ReleaseAccess access,
            Long installationId,
            String logicalKey,
            ResolvedBinding target,
            String bindingDigest,
            String bindingSetDigest,
            String contentDigest,
            long expectedRevision,
            Instant createdAt
    );

    record InstallationBindingState(
            Long installationId,
            InstallationState state,
            boolean hasSuccessfulSteps,
            long planRevision,
            String bundleDigest
    ) {
        public InstallationBindingState {
            if (installationId == null || installationId <= 0) {
                throw new IllegalArgumentException("installationId must be positive");
            }
            if (state == null) {
                throw new IllegalArgumentException("state must not be null");
            }
            if (planRevision < 0) {
                throw new IllegalArgumentException("planRevision must not be negative");
            }
            if (bundleDigest == null || !bundleDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("bundleDigest must be a lowercase SHA-256 value");
            }
        }
    }

    record CurrentBindingAccess(
            Long installationId,
            InstallationState installationState,
            BindingSnapshot binding
    ) {
        public CurrentBindingAccess {
            if (installationId == null || installationId <= 0) {
                throw new IllegalArgumentException("installationId must be positive");
            }
            if (installationState == null) {
                throw new IllegalArgumentException("installationState must not be null");
            }
            if (binding == null) {
                throw new IllegalArgumentException("binding must not be null");
            }
        }
    }
}
