package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.application.file.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Owning RAW boundary: actual stat/chunk receipts and bytes, with no invented File/archive identity. */
public record SandboxNativeExecutionResult(SandboxExecutionResult execution,List<SandboxFileReadResult> outputs) {
    public SandboxNativeExecutionResult {
        Objects.requireNonNull(execution);outputs=List.copyOf(outputs);
        if(!execution.artifacts().isEmpty() || outputs.size()>16)throw new IllegalArgumentException("invalid Sandbox native capture");
        var paths=new HashSet<String>();long bytes=0;
        for(var output:outputs) {
            bytes=Math.addExact(bytes,output.sizeBytes());
            if(!execution.sandboxId().equals(output.sandboxId()) || !paths.add(output.path().value()) || bytes>67108864
                    || !SandboxContentDigests.sha256(output.bytes()).equals(output.digest()))
                throw new IllegalArgumentException("invalid Sandbox native capture source");
        }
    }
    @Override public String toString() {
        return "SandboxNativeExecutionResult[status="+execution.status()+", sandboxId="+execution.sandboxId()+", capturedOutputs="+outputs.size()+"]";
    }
}
