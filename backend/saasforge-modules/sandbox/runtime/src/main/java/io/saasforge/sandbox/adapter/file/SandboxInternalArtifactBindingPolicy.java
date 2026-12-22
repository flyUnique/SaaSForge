package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.port.InternalArtifactBindingPolicy;

import java.util.Set;

public final class SandboxInternalArtifactBindingPolicy implements InternalArtifactBindingPolicy {

    public static final String BIZ_TYPE = "SANDBOX_WORKSPACE_ARTIFACT";
    private static final Set<String> WORKSPACE_ROLES = Set.of(
            "INPUT",
            "OUTPUT",
            "STDOUT",
            "STDERR",
            "SNAPSHOT",
            "DIAGNOSTIC"
    );

    @Override
    public String bizType() {
        return BIZ_TYPE;
    }

    @Override
    public Set<String> creatableRoles() {
        return WORKSPACE_ROLES;
    }

    @Override
    public Set<String> deletableRoles() {
        return WORKSPACE_ROLES;
    }
}
