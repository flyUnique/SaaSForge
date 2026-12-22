package io.saasforge.sandbox.application.reconcile;

import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

public final class SandboxOperationReconciler {
    private static final Logger LOG = LoggerFactory.getLogger(SandboxOperationReconciler.class);

    private static final SandboxActorRef ACTOR =
            new SandboxActorRef("SYSTEM", null, "sandbox-operation-reconciler");

    private final SandboxOperationRepository operations;
    private final SandboxGateway gateway;

    public SandboxOperationReconciler(SandboxOperationRepository operations, SandboxGateway gateway) {
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
    }

    public int runOnce(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<SandboxOperation> unknownOperations = operations.findUnknown(limit);
        int submitted = 0;
        for (SandboxOperation operation : unknownOperations) {
            try {
                gateway.reconcile(new ReconcileSandboxOperationCommand(
                    operation.scope(),
                    ACTOR,
                    operation.id()
                ));
                submitted++;
            } catch (RuntimeException exception) {
                LOG.warn(
                        "Sandbox reconciliation deferred operationId={} errorType={}", operation.id(), exception.getClass().getSimpleName());
            }
        }
        return submitted;
    }
}
