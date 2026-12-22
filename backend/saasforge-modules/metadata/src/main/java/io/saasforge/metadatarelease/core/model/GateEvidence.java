package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** Native proof for one exact prepared subject; no user-facing endpoint accepts arbitrary evidence. */
public record GateEvidence(
        @JsonSerialize(using = ToStringSerializer.class) Long id,
        Kind kind,
        Subject subject,
        Outcome outcome,
        String validatorVersion,
        ReleaseActor actor,
        Instant issuedAt,
        Instant expiresAt,
        String evidenceDigest
) {
    public enum Kind { VALIDATION, COMPILATION, CONNECTION, APPROVAL, PREVIEW, READINESS, SECURITY }
    public enum Outcome { PASSED, REJECTED }

    public GateEvidence {
        id = ReleaseModelRules.positive(id,"evidenceId");
        Objects.requireNonNull(kind,"kind"); Objects.requireNonNull(subject,"subject"); Objects.requireNonNull(outcome,"outcome");
        validatorVersion = ReleaseModelRules.identity(validatorVersion,"validatorVersion");
        Objects.requireNonNull(actor,"actor");
        if (!Set.of(PrincipalType.SYS_USER,PrincipalType.SYSTEM).contains(actor.type())) throw new IllegalArgumentException("RELEASE_GATE_ACTOR_INVALID");
        if (kind == Kind.APPROVAL && actor.type() != PrincipalType.SYS_USER) throw new IllegalArgumentException("RELEASE_APPROVAL_ACTOR_REQUIRED");
        Objects.requireNonNull(issuedAt,"issuedAt"); Objects.requireNonNull(expiresAt,"expiresAt");
        if (!expiresAt.isAfter(issuedAt) || (kind == Kind.PREVIEW && expiresAt.isAfter(issuedAt.plusSeconds(600))))
            throw new IllegalArgumentException("RELEASE_GATE_EXPIRY_INVALID");
        evidenceDigest = ReleaseModelRules.digest(evidenceDigest,"evidenceDigest");
    }

    public boolean currentFor(Subject expected,Instant now) {
        return subject.equals(expected) && !now.isBefore(issuedAt) && now.isBefore(expiresAt);
    }

    public record Subject(
            @JsonSerialize(using = ToStringSerializer.class) Long materialId,
            @JsonSerialize(using = ToStringSerializer.class) Long installationId,
            long planRevision,
            ArtifactRef source,
            NativeMetadataOwner owner,
            String materialDigest,
            String targetDigest,
            String dependencyDigest,
            String bindingDigest,
            String filesDigest
    ) {
        public Subject {
            materialId = ReleaseModelRules.positive(materialId,"materialId");
            installationId = ReleaseModelRules.positive(installationId,"installationId");
            if (planRevision <= 0) throw new IllegalArgumentException("RELEASE_GATE_REVISION_INVALID");
            Objects.requireNonNull(source,"source"); Objects.requireNonNull(owner,"owner");
            materialDigest = ReleaseModelRules.digest(materialDigest,"materialDigest");
            targetDigest = ReleaseModelRules.digest(targetDigest,"targetDigest");
            dependencyDigest = ReleaseModelRules.digest(dependencyDigest,"dependencyDigest");
            bindingDigest = ReleaseModelRules.digest(bindingDigest,"bindingDigest");
            filesDigest = ReleaseModelRules.digest(filesDigest,"filesDigest");
        }
    }
}
