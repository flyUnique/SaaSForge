package io.saasforge.agent.port.metadata;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import java.util.Objects;

/** Trusted package receipt proof. This only admits planning; execution still checks actual live references. */
public record AgentPlannedVersionWithdrawal(AgentActiveVersionReference consumer, NativeInstallationReference installation,
        NativeMetadataRevision.StateDigest installedState) {
    public AgentPlannedVersionWithdrawal { Objects.requireNonNull(consumer); Objects.requireNonNull(installation); Objects.requireNonNull(installedState); }
}
