package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Optional;

public interface SandboxOperationResultRepository {

    void insertIfAbsent(SandboxOperationResultRecord result);

    Optional<SandboxOperationResultRecord> findByOperationId(SandboxRuntimeScope scope, Long operationId);
}
