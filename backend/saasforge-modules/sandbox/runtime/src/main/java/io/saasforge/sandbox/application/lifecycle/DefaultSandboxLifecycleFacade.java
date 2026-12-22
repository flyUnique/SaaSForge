package io.saasforge.sandbox.application.lifecycle;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public final class DefaultSandboxLifecycleFacade implements SandboxLifecycleFacade {

    private final SandboxGateway gateway;
    private final SandboxOperationRepository operations;
    private final SandboxRuntimeProperties properties;
    private final Clock clock;

    public DefaultSandboxLifecycleFacade(
            SandboxGateway gateway,
            SandboxOperationRepository operations,
            SandboxRuntimeProperties properties,
            Clock clock
    ) {
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public SandboxInstanceView createAndWait(CreateSandboxCommand command, Duration waitTimeout) {
        CreateSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstanceView created = gateway.create(requiredCommand);
        waitForSucceededOperation(
                requiredCommand.scope(),
                created.sandboxId(),
                requiredCommand.idempotencyKey(),
                deadline(waitTimeout));
        return inspect(new InspectSandboxCommand(
                requiredCommand.scope(),
                requiredCommand.actor(),
                created.sandboxId()));
    }

    @Override
    public SandboxInstanceView renewAndWait(RenewSandboxCommand command, Duration waitTimeout) {
        RenewSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstanceView renewing = gateway.renew(requiredCommand);
        waitForSucceededOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                requiredCommand.idempotencyKey(),
                deadline(waitTimeout));
        return inspect(new InspectSandboxCommand(
                requiredCommand.scope(),
                requiredCommand.actor(),
                renewing.sandboxId()));
    }

    @Override
    public SandboxInstanceView pauseAndWait(PauseSandboxCommand command, Duration waitTimeout) {
        PauseSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstanceView pausing = gateway.pause(requiredCommand);
        waitForSucceededOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                requiredCommand.idempotencyKey(),
                deadline(waitTimeout));
        return inspect(new InspectSandboxCommand(
                requiredCommand.scope(),
                requiredCommand.actor(),
                pausing.sandboxId()));
    }

    @Override
    public SandboxInstanceView resumeAndWait(ResumeSandboxCommand command, Duration waitTimeout) {
        ResumeSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstanceView resuming = gateway.resume(requiredCommand);
        waitForSucceededOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                requiredCommand.idempotencyKey(),
                deadline(waitTimeout));
        return inspect(new InspectSandboxCommand(
                requiredCommand.scope(),
                requiredCommand.actor(),
                resuming.sandboxId()));
    }

    @Override
    public SandboxInstanceView terminateAndWait(RequestSandboxTerminateCommand command, Duration waitTimeout) {
        RequestSandboxTerminateCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstanceView terminating = gateway.requestTerminate(requiredCommand);
        waitForSucceededOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                requiredCommand.idempotencyKey(),
                deadline(waitTimeout));
        return inspect(new InspectSandboxCommand(
                requiredCommand.scope(),
                requiredCommand.actor(),
                terminating.sandboxId()));
    }

    @Override
    public SandboxInstanceView inspect(InspectSandboxCommand command) {
        return gateway.inspect(Objects.requireNonNull(command, "command must not be null"));
    }

    private Instant deadline(Duration waitTimeout) {
        Duration timeout = Objects.requireNonNull(waitTimeout, "waitTimeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("waitTimeout must be positive");
        }
        return clock.instant().plus(timeout);
    }

    private SandboxOperation waitForSucceededOperation(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String idempotencyKey,
            Instant deadline
    ) {
        while (true) {
            SandboxOperation operation = operations.findByIdempotencyKey(scope, sandboxId, idempotencyKey)
                    .orElseThrow(() -> new SandboxException(new SandboxError(
                            "SANDBOX_OPERATION_NOT_FOUND",
                            SandboxErrorCategory.PERMANENT,
                            "sandbox lifecycle operation was not found",
                            false)));
            if (operation.status() == SandboxOperationStatus.SUCCEEDED) {
                return operation;
            }
            if (isTerminal(operation.status())) {
                throw new SandboxException(operation.error() == null
                        ? lifecycleFailedError()
                        : operation.error());
            }
            if (!clock.instant().isBefore(deadline)) {
                throw new SandboxException(new SandboxError(
                        "SANDBOX_OPERATION_TIMED_OUT",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "sandbox lifecycle operation remains submitted; inspect the existing operation",
                        false));
            }
            sleep(remaining(deadline));
        }
    }

    private Duration remaining(Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            return Duration.ofMillis(1);
        }
        return remaining;
    }

    private void sleep(Duration remaining) {
        Duration pollInterval = properties.getExecution().getPollInterval();
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            pollInterval = Duration.ofMillis(200);
        }
        Duration sleep = remaining.compareTo(pollInterval) < 0 ? remaining : pollInterval;
        try {
            Thread.sleep(sleep.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SandboxException(new SandboxError(
                    "SANDBOX_WAIT_INTERRUPTED",
                    SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                    "sandbox lifecycle wait was interrupted after submission; inspect the existing operation",
                    false));
        }
    }

    private static boolean isTerminal(SandboxOperationStatus status) {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED
                || status == SandboxOperationStatus.UNKNOWN;
    }

    private static SandboxError lifecycleFailedError() {
        return new SandboxError(
                "SANDBOX_LIFECYCLE_OPERATION_FAILED",
                SandboxErrorCategory.PERMANENT,
                "sandbox lifecycle operation failed",
                false);
    }
}
