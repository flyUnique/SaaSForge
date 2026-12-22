package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;

import java.util.Objects;

public final class ReleaseAdmissionService {

    private final ReleaseInstallationRepository installations;

    public ReleaseAdmissionService(ReleaseInstallationRepository installations) {
        this.installations = Objects.requireNonNull(installations, "installations");
    }

    public void require(
            ReleaseAccess access,
            Long bindingId,
            String resourceType,
            Long localVersionId,
            boolean validationOnly
    ) {
        Objects.requireNonNull(access, "access");
        requirePositive(bindingId, "bindingId");
        requireText(resourceType, "resourceType");
        requirePositive(localVersionId, "localVersionId");
        ReleaseInstallationRepository.AdmissionRecord admission = installations.findAdmission(
                access.appId(), bindingId, resourceType, localVersionId)
                .orElseThrow(() -> failure("METADATA_RELEASE_RESOURCE_NOT_INSTALLED"));
        if (admission.bundleSchemaVersion() != 2 || admission.referenceSchemaVersion() != 2) {
            throw failure("METADATA_RELEASE_HISTORICAL_INSTALLATION_READ_ONLY");
        }
        if (validationOnly && !Objects.equals(access.operationTenantId(), admission.operationTenantId())) {
            throw failure("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
        }
        if (!admission.resourceAvailable()) {
            throw failure("METADATA_RELEASE_RESOURCE_REVOKED");
        }
        if (validationOnly && admission.state() == InstallationState.INSTALLING) {
            return;
        }
        if (admission.state() != InstallationState.READY || !admission.releaseSetReady()) {
            throw failure("METADATA_RELEASE_INSTALLATION_NOT_READY");
        }
    }

    /** The saasforge digest identifies the whole preparation, separately from native sealed content. */
    public io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference requireExact(
            ReleaseAccess access,Long installationId,String type,Long versionId,String installedDigest) {
        require(access,installationId,type,versionId,false);
        if (installedDigest == null || !installedDigest.matches("[0-9a-f]{64}")) throw failure("METADATA_RELEASE_BINDING_MISMATCH");
        var matches = installations.findInstalled(access.appId(),installationId).stream()
                .filter(mapping -> mapping.source().key().resourceType().equals(type)
                        && Objects.equals(mapping.localVersionId(),versionId) && mapping.installedDigest().equals(installedDigest)).toList();
        if (matches.size() != 1 || matches.getFirst().preparation() == null || matches.getFirst().preparation().candidate() == null)
            throw failure("METADATA_RELEASE_BINDING_MISMATCH");
        return matches.getFirst().preparation();
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }
}
