package io.saasforge.metadata.installation;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

public record NativeInstallationReference(@JsonSerialize(using = ToStringSerializer.class) Long installationId, long planRevision, String materialDigest) {
    public NativeInstallationReference {
        installationId = NativeMetadataRules.positive(installationId, "installationId");
        if (planRevision < 1) throw new IllegalArgumentException("planRevision must be positive");
        materialDigest = NativeMetadataRules.digest(materialDigest);
    }
}
