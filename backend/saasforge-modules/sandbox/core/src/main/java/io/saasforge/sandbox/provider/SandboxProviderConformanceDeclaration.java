package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record SandboxProviderConformanceDeclaration(
        boolean bindingPreparation,
        Set<SandboxOperationType> supportedOperations
) {

    public SandboxProviderConformanceDeclaration(boolean bindingPreparation, Collection<SandboxOperationType> supportedOperations) {
        this(bindingPreparation, copySupportedOperations(supportedOperations));
    }

    public SandboxProviderConformanceDeclaration {
        Objects.requireNonNull(supportedOperations, "supportedOperations must not be null");
        supportedOperations = supportedOperations.isEmpty()
                ? Set.of()
                : Set.copyOf(supportedOperations);
    }

    public static SandboxProviderConformanceDeclaration completeBaseline() {
        return new SandboxProviderConformanceDeclaration(true, EnumSet.allOf(SandboxOperationType.class));
    }

    public static SandboxProviderConformanceDeclaration sandboxFunctionRuntime() {
        EnumSet<SandboxOperationType> operations = EnumSet.allOf(SandboxOperationType.class);
        operations.removeAll(Set.of(SandboxOperationType.PROCESS_RESIZE, SandboxOperationType.FILE_WATCH,
                SandboxOperationType.PORT_EXPOSE, SandboxOperationType.PORT_RESOLVE,
                SandboxOperationType.PORT_REQUEST, SandboxOperationType.PORT_REVOKE));
        return new SandboxProviderConformanceDeclaration(true, operations);
    }

    public boolean completeBaselineDeclared() {
        return bindingPreparation && supportedOperations.containsAll(EnumSet.allOf(SandboxOperationType.class));
    }

    public void validateCompleteBaseline() {
        if (!completeBaselineDeclared()) {
            throw new IllegalArgumentException("provider must declare the complete sandbox baseline");
        }
    }

    public void validateRuntimeBaseline() {
        if (!bindingPreparation || !supportedOperations.containsAll(Set.of(
                SandboxOperationType.SANDBOX_CREATE, SandboxOperationType.SANDBOX_INSPECT,
                SandboxOperationType.SANDBOX_KILL, SandboxOperationType.PROCESS_START,
                SandboxOperationType.PROCESS_WAIT, SandboxOperationType.PROCESS_KILL,
                SandboxOperationType.FILE_READ, SandboxOperationType.FILE_WRITE))) {
            throw new IllegalArgumentException("provider must declare the minimum sandbox runtime baseline");
        }
    }

    private static Set<SandboxOperationType> copySupportedOperations(Collection<SandboxOperationType> supportedOperations) {
        Objects.requireNonNull(supportedOperations, "supportedOperations must not be null");
        return supportedOperations.isEmpty()
                ? Set.of()
                : EnumSet.copyOf(supportedOperations);
    }
}
