package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Clock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Prepares a binding under the caller's owner and credential locks. It does not authorize or persist it. */
public final class CredentialBindingPreparation {
    private CredentialBindingPreparation() { }

    public static CredentialBinding scoped(BindCredentialCommand command, CredentialRepository records,
            CredentialBindingRepository bindings, MetadataMaintenanceActor actor, Supplier<Long> ids, Clock clock) {
        return scoped(command, records, bindings, actor, ids, clock, facts -> { });
    }

    static CredentialBinding scoped(BindCredentialCommand command, CredentialRepository records,
            CredentialBindingRepository bindings, MetadataMaintenanceActor actor, Supplier<Long> ids, Clock clock,
            Consumer<CredentialMaterialFacts> validateSigningMaterial) {
        if (!command.scoped()) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPED_BINDING_REQUIRED");
        }
        CredentialSecurity.requireCompatibleOwners(command.scope(), command.consumerScope());
        var root = activeRoot(command, records, clock, validateSigningMaterial);
        if (command.fixedMaterialVersion() != null && command.fixedMaterialVersion() != root.currentVersion()) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_MATERIAL_VERSION_MISMATCH");
        }
        var policy = command.consumerPolicy();
        long generation = Math.addExact(bindings.lastGeneration(command.consumerScope(), command.consumer(),
                command.purpose(), policy.target()), 1);
        return new CredentialBinding(ids.get(), command.scope(), root.id(), command.consumer(),
                command.purpose(), policy.target(), command.scheme(), root.policyGeneration(), generation, null,
                command.allowedScopes(), command.audience(), CredentialBinding.Status.ACTIVE, 0, actor, clock.instant(),
                null, null, command.consumerScope(), policy, command.fixedMaterialVersion());
    }

    static CredentialRecord activeRoot(BindCredentialCommand command, CredentialRepository records, Clock clock) {
        return activeRoot(command, records, clock, facts -> { });
    }

    private static CredentialRecord activeRoot(BindCredentialCommand command, CredentialRepository records, Clock clock,
            Consumer<CredentialMaterialFacts> validateSigningMaterial) {
        var root = records.findForUpdate(command.scope(), command.credentialId())
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        if (root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !root.expiresAt().isAfter(clock.instant())) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_INACTIVE");
        }
        if (root.kind() != command.scheme().kind()) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_KIND_MISMATCH");
        }
        if (!command.scheme().acceptsCloudVendor(root.cloudVendor())) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_CLOUD_VENDOR_MISMATCH");
        }
        if (root.kind() == CredentialKind.SIGNING_KEY) {
            var version = records.version(root.scope(), root.id(), root.currentVersion())
                    .orElseThrow(() -> new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_VERSION_NOT_FOUND"));
            if (!command.scheme().acceptsSigningAlgorithm(version.materialFacts().signingAlgorithm())) {
                throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
            }
            validateSigningMaterial.accept(version.materialFacts());
        }
        return root;
    }
}
