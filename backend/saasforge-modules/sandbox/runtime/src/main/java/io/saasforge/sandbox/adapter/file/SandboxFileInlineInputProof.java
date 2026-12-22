package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;

public record SandboxFileInlineInputProof(SandboxRuntimeScope scope, Long sandboxId, String key,
        SandboxInlineInputWitness.Input input, SandboxInlineInputWitness witness, SandboxArtifactReference artifact)
        implements SystemFileStorageProof {

    public static final String ROLE = "INPUT";
    public static final String PURPOSE = "sandbox_inline_input";

    public static boolean protects(String bizType, String role) {
        return SandboxInternalArtifactBindingPolicy.BIZ_TYPE.equals(bizType) && ROLE.equals(role);
    }

    public String reference() {
        return "sandbox-input:" + sandboxId;
    }

    public static String key(SandboxInlineInputWitness witness, SandboxInlineInputWitness.Input input) {
        String creationKey = witness.creation().idempotencyKey();
        String suffix = ":sandbox-create";
        if (!creationKey.endsWith(suffix) || creationKey.length() == suffix.length()) {
            throw new IllegalArgumentException("Sandbox inline input requires an original CREATE key");
        }
        return creationKey.substring(0, creationKey.length() - suffix.length()) + ":stage-input:" + input.path().value();
    }
}
