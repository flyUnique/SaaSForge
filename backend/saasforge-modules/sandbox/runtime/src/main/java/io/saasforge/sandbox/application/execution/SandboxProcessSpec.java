package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record SandboxProcessSpec(
        String executable,
        List<String> args,
        SandboxWorkspacePath cwd,
        Map<String, String> environmentLiterals,
        SandboxProcessLimits limits
) {

    public SandboxProcessSpec {
        executable = nonBlank(executable, "executable");
        args = List.copyOf(Objects.requireNonNull(args, "args must not be null"));
        args.forEach(argument -> nonBlank(argument, "argument"));
        Objects.requireNonNull(cwd, "cwd must not be null");
        environmentLiterals = Map.copyOf(Objects.requireNonNull(environmentLiterals, "environmentLiterals must not be null"));
        environmentLiterals.forEach((key, value) -> {
            nonBlank(key, "environment literal key");
            nonBlank(value, "environment literal value");
        });
        Objects.requireNonNull(limits, "limits must not be null");
    }

    @Override
    public String toString() {
        return "SandboxProcessSpec[executable=" + executable
                + ", args=[REDACTED], cwd=" + cwd
                + ", environment=[REDACTED], limits=" + limits + "]";
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
