package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;

import java.util.Objects;
import java.util.Optional;

public final class SandboxQueryService {

    private final SandboxInstanceRepository instances;
    private final SandboxOperationResultRepository operationResults;
    private final SandboxOperationResultCodec resultCodec;

    public SandboxQueryService(
            SandboxInstanceRepository instances,
            SandboxOperationResultRepository operationResults,
            SandboxOperationResultCodec resultCodec
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.operationResults = Objects.requireNonNull(operationResults, "operationResults must not be null");
        this.resultCodec = Objects.requireNonNull(resultCodec, "resultCodec must not be null");
    }

    public SandboxInstanceView inspect(SandboxRuntimeScope scope, Long sandboxId) {
        SandboxInstance instance = instances.findById(
                        Objects.requireNonNull(scope, "scope must not be null"),
                        requirePositive(sandboxId, "sandboxId"))
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
        return toView(instance);
    }

    public SandboxOperationResultView operationResult(SandboxRuntimeScope scope, Long operationId) {
        return operationResults.findByOperationId(
                        Objects.requireNonNull(scope, "scope must not be null"),
                        requirePositive(operationId, "operationId"))
                .map(resultCodec::view)
                .orElseThrow(() -> notFound(
                        "SANDBOX_OPERATION_RESULT_NOT_FOUND",
                        "Sandbox operation result was not found"));
    }

    static SandboxInstanceView toView(SandboxInstance instance) {
        SandboxInstance aggregate = Objects.requireNonNull(instance, "instance must not be null");
        return new SandboxInstanceView(
                aggregate.id(),
                aggregate.scope(),
                aggregate.status(),
                aggregate.ownerType(),
                aggregate.ownerRef(),
                aggregate.templateCode(),
                aggregate.templateVersion(),
                aggregate.profileCode(),
                aggregate.profileVersion(),
                aggregate.providerCode(),
                aggregate.protocolVersion(),
                aggregate.providerScopeTag(),
                Optional.of(aggregate.expiresAt()),
                aggregate.createdAt(),
                aggregate.updatedAt()
        );
    }

    public static SandboxOperationView toView(SandboxOperation operation) {
        SandboxOperation aggregate = Objects.requireNonNull(operation, "operation must not be null");
        return new SandboxOperationView(
                aggregate.id(),
                aggregate.sandboxId(),
                aggregate.operationType(),
                aggregate.status(),
                aggregate.idempotencyKey(),
                aggregate.canonicalRequestDigest(),
                Optional.ofNullable(aggregate.error()),
                aggregate.createdAt(),
                aggregate.updatedAt(),
                aggregate.versionNo(),
                Optional.ofNullable(aggregate.origin())
        );
    }

    static SandboxProcessView toView(SandboxProcess process, String executable) {
        SandboxProcess aggregate = Objects.requireNonNull(process, "process must not be null");
        return new SandboxProcessView(
                aggregate.id(),
                aggregate.sandboxId(),
                aggregate.status(),
                requireText(executable, "executable"),
                aggregate.exitCode(),
                aggregate.createdAt(),
                aggregate.updatedAt()
        );
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static SandboxException notFound(String code, String message) {
        return new SandboxException(new SandboxError(code, SandboxErrorCategory.PERMANENT, message, false));
    }
}
