package io.saasforge.managedfunction.adapter.binding;

import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class DefaultManagedFunctionBoundInvocationService implements ManagedFunctionBoundInvocationService {

    private final FunctionDefinitionRegistry registry;
    private final List<LocalFunctionExecutor> localExecutors;
    private final Map<ManagedFunctionTransport, RemoteFunctionInvoker> remoteInvokers;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;
    private final Clock clock;

    public DefaultManagedFunctionBoundInvocationService(
            FunctionDefinitionRegistry registry,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            Clock clock
    ) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.localExecutors = List.copyOf(Objects.requireNonNull(localExecutors, "localExecutors must not be null"));
        this.remoteInvokers = Objects.requireNonNull(remoteInvokers, "remoteInvokers must not be null").stream()
                .collect(Collectors.toUnmodifiableMap(RemoteFunctionInvoker::transport, Function.identity()));
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ManagedFunctionInvokeResult invoke(
            ManagedFunctionRouteBinding binding,
            ManagedFunctionInvokeCommand command,
            ManagedFunctionTransportHeaders headers
    ) {
        return invoke(binding, command, headers, null);
    }

    @Override
    public ManagedFunctionInvokeResult invoke(ManagedFunctionRouteBinding binding, ManagedFunctionInvokeCommand command,
            ManagedFunctionTransportHeaders headers, LocalFunctionExecutor.Origin origin) {
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(headers, "headers must not be null");
        if (!binding.functionCode().equals(command.functionCode())) {
            throw permanentFailure("FUNCTION_BINDING_MISMATCH", "bound route functionCode does not match command");
        }
        FunctionDefinition definition = registry.find(command.functionCode())
                .orElseThrow(() -> permanentFailure("UNKNOWN_FUNCTION", "unknown functionCode: " + command.functionCode()));
        if (definition.requiresBoundBearerGrant() && headers.bearerGrant().isEmpty()) {
            throw permanentFailure("BOUND_AUTHORITY_REQUIRED", "managed function requires an owned bound invocation");
        }
        validateCommand(command, definition, binding.target());
        if (command.invocationMode() == InvocationMode.ASYNC) {
            throw permanentFailure("ASYNC_BOUND_INVOCATION_UNSUPPORTED", "bound invocation only supports SYNC");
        }
        if (binding.target().transport() == ManagedFunctionTransport.LOCAL) {
            if (!headers.isEmpty()) {
                return failed("UNSUPPORTED_TRANSPORT_HEADERS", "LOCAL invocation cannot receive transport headers", false, null);
            }
            Map<String, Object> output = localExecutor(command.functionCode()).execute(new LocalFunctionExecutor.Invocation(command, binding.target(), binding, origin));
            return complete(definition, output, "local-" + invocationCode(command));
        }
        return invokeRemote(binding.target(), command, definition, headers);
    }

    private ManagedFunctionInvokeResult invokeRemote(
            ManagedFunctionTargetSnapshot target,
            ManagedFunctionInvokeCommand command,
            FunctionDefinition definition,
            ManagedFunctionTransportHeaders headers
    ) {
        RemoteFunctionInvoker invoker = remoteInvoker(target.transport());
        Instant issuedAt = clock.instant();
        Duration timeout = definition.timeout();
        if (headers.bearerGrant().isPresent()) {
            var remaining = headers.bearerGrant().orElseThrow().remaining();
            if (remaining.isZero() || remaining.isNegative()) {
                return failed("BOUND_CREDENTIAL_EXPIRED", "bound authorization expired", false, null);
            }
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
        }
        Instant expiresAt = issuedAt.plus(timeout);
        byte[] envelope = envelopeCodec.encodeInvocationBytes(
                command.functionCode(),
                invocationCode(command),
                InvocationMode.SYNC,
                requireJobId(command.jobId()),
                command.tenantId(),
                command.appId(),
                null,
                issuedAt,
                expiresAt,
                command.input(),
                null
        );
        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target, envelope, false, headers);
        return switch (outcome) {
            case ManagedFunctionInvocationOutcome.Completed completed -> {
                if (completed.result().executionStatus() == ExecutionStatus.COMPLETED) {
                    yield complete(definition, completed.result().output(), completed.result().runtimeRequestId());
                }
                yield completed.result();
            }
            case ManagedFunctionInvocationOutcome.Rejected rejected ->
                    failed(rejected.code(), rejected.message(), false, null);
            case ManagedFunctionInvocationOutcome.AcceptanceUnknown unknown ->
                    failed("ACCEPTANCE_UNKNOWN", unknown.message(), true, null);
            case ManagedFunctionInvocationOutcome.Accepted accepted ->
                    failed("UNEXPECTED_ACCEPTED", "SYNC invocation must not return ACCEPTED", false,
                            accepted.providerRequestId());
        };
    }

    private void validateCommand(
            ManagedFunctionInvokeCommand command,
            FunctionDefinition definition,
            ManagedFunctionTargetSnapshot target
    ) {
        if (!target.enabled()) {
            throw permanentFailure("TARGET_DISABLED", "bound route target is disabled");
        }
        if (target.invocationMode() != command.invocationMode()) {
            throw permanentFailure("TARGET_MODE_MISMATCH", "bound route target invocationMode does not match command");
        }
        if (!definition.allowedModes().contains(command.invocationMode())) {
            throw permanentFailure("MODE_NOT_ALLOWED", "invocationMode is not allowed for " + command.functionCode());
        }
        if (!definition.allowedTransports().contains(target.transport())) {
            throw permanentFailure("TRANSPORT_NOT_ALLOWED", "transport is not allowed for " + command.functionCode());
        }
        envelopeCodec.payloadValidator().validateInput(definition, command.input());
    }

    private ManagedFunctionInvokeResult complete(
            FunctionDefinition definition,
            Map<String, Object> output,
            String runtimeRequestId
    ) {
        envelopeCodec.payloadValidator().validateOutput(definition, output);
        return ManagedFunctionInvokeResult.completed(output, runtimeRequestId);
    }

    private LocalFunctionExecutor localExecutor(String functionCode) {
        return localExecutors.stream()
                .filter(executor -> executor.supports(functionCode))
                .findFirst()
                .orElseThrow(() -> permanentFailure(
                        "LOCAL_EXECUTOR_MISSING", "no local executor for " + functionCode));
    }

    private RemoteFunctionInvoker remoteInvoker(ManagedFunctionTransport transport) {
        RemoteFunctionInvoker invoker = remoteInvokers.get(transport);
        if (invoker == null) {
            throw permanentFailure("REMOTE_INVOKER_MISSING", "no remote invoker for " + transport);
        }
        return invoker;
    }

    private static ManagedFunctionInvokeResult failed(
            String code,
            String message,
            boolean retryable,
            String runtimeRequestId
    ) {
        return ManagedFunctionInvokeResult.failed(
                new ManagedFunctionInvokeResult.ManagedFunctionError(code, message, retryable),
                runtimeRequestId
        );
    }

    private static String invocationCode(ManagedFunctionInvokeCommand command) {
        if (command.invocationCode() == null || command.invocationCode().isBlank()) {
            return "bound-" + requireJobId(command.jobId());
        }
        return command.invocationCode();
    }

    private static String requireJobId(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            throw permanentFailure("JOB_ID_REQUIRED", "jobId is required");
        }
        return jobId;
    }

    private static IllegalArgumentException permanentFailure(String code, String message) {
        return new IllegalArgumentException(code + ": " + message);
    }
}
