package io.saasforge.sandbox.application.execution;

public interface SandboxExecutionFacade {

    SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command);

    default boolean supportsNativeSelection() {return false;}

    default boolean supportsNativeLimits() {return false;}

    default boolean supportsNativeCapture() {return false;}

    default SandboxNativeExecutionResult captureAndWait(ExecuteSandboxProcessCommand command,SandboxExecutionLimits limits) {
        throw new UnsupportedOperationException("Sandbox executor does not support native RAW capture");
    }

    default SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command,SandboxExecutionLimits limits) {
        throw new UnsupportedOperationException("Sandbox executor does not support original native execution limits");
    }
}
