package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactArchiveWitness;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Instant;

public record SandboxFileArchiveProof(SandboxRuntimeScope scope, Long sandboxId, SandboxWorkspacePath path,
        String key, String contentType, long size, String digest, SandboxArtifactArchiveWitness witness)
        implements SystemFileStorageProof {

    public static final String ROLE = "OUTPUT";
    public static final String PURPOSE = "sandbox-output-archive";

    public static boolean protects(String bizType, String role) {
        return SandboxInternalArtifactBindingPolicy.BIZ_TYPE.equals(bizType) && ROLE.equals(role);
    }

    public String reference() {
        return "sandbox-operation:" + witness.terminalOperationId();
    }

    public boolean matchesLiveInstance(SandboxInstance instance, Instant now) {
        return instance.status() == SandboxInstanceStatus.RUNNING && instance.fencingToken() == witness.fence()
                && instance.expiresAt().isAfter(now) && witness.deadline().isAfter(now);
    }
}
