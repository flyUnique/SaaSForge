package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ValidationReport;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Set;

/** Records a completed owned check; native preparation never supplies a human approval. */
final class OwnedPreparationEvidence {
    private OwnedPreparationEvidence() { }

    static void requireScope(InstallScope scope,InstallInput input) {
        var material = input.material();
        if (!material.appId().equals(scope.access().appId()) || !material.operationTenantId().equals(scope.access().operationTenantId())
                || !material.installationId().equals(scope.installationId()) || material.planRevision() != scope.planRevision()
                || !material.requestedBy().equals(scope.access().actor()))
            throw new IllegalArgumentException("RELEASE_PREPARATION_SCOPE_MISMATCH");
    }

    static PreparedArtifact checked(InstallScope scope, InstallInput input, NativeCandidateRef candidate,
            ValidationReport validation, String contractVersion, Set<GateEvidence.Kind> requiredGates, Clock clock) {
        return checked(scope, input, PreparationMode.NATIVE_CANDIDATE, candidate, validation, contractVersion, requiredGates, clock);
    }

    static PreparedArtifact checkedPortable(InstallScope scope, InstallInput input, ValidationReport validation,
            String contractVersion, Clock clock) {
        return checked(scope, input, PreparationMode.PORTABLE_MATERIAL, null, validation, contractVersion,
                Set.of(GateEvidence.Kind.VALIDATION), clock);
    }

    static PreparedArtifact checkedPortableReadiness(InstallScope scope, InstallInput input, ValidationReport validation,
            String contractVersion, String resourceDigest, Clock clock) {
        var prepared = checked(scope, input, PreparationMode.PORTABLE_MATERIAL, null, validation, contractVersion,
                Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.READINESS), clock);
        var proofs = new ArrayList<>(prepared.evidence());
        var now = clock.instant();
        proofs.add(new GateEvidence(MybatisPlusIdGenerator.nextId(), GateEvidence.Kind.READINESS, prepared.subject(),
                validation.valid() ? GateEvidence.Outcome.PASSED : GateEvidence.Outcome.REJECTED,
                contractVersion, scope.executor(), now, now.plusSeconds(600), resourceDigest));
        return new PreparedArtifact(input.material(), prepared.mode(), null, prepared.requiredGates(), proofs, validation);
    }

    private static PreparedArtifact checked(InstallScope scope, InstallInput input, PreparationMode mode, NativeCandidateRef candidate,
            ValidationReport validation, String contractVersion, Set<GateEvidence.Kind> requiredGates, Clock clock) {
        requireScope(scope,input);
        var material = input.material();
        var proofs = new ArrayList<GateEvidence>();
        input.previous().ifPresent(previous -> proofs.addAll(previous.evidence()));
        var prepared = new PreparedArtifact(material,mode,candidate,
                requiredGates,proofs,validation);
        var now = clock.instant();
        proofs.add(new GateEvidence(MybatisPlusIdGenerator.nextId(),GateEvidence.Kind.VALIDATION,prepared.subject(),
                validation.valid() ? GateEvidence.Outcome.PASSED : GateEvidence.Outcome.REJECTED,
                contractVersion,scope.executor(),now,now.plusSeconds(600),validation.evidenceDigest()));
        return new PreparedArtifact(material,prepared.mode(),candidate,prepared.requiredGates(),proofs,validation);
    }
}
