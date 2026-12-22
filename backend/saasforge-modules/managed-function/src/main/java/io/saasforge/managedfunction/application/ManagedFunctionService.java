package io.saasforge.managedfunction.application;

import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionNativeCall;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionOwnedAsyncAuthority;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class ManagedFunctionService {

    private static final Logger log = LoggerFactory.getLogger(ManagedFunctionService.class);

    private final FunctionDefinitionRegistry registry;
    private final ManagedFunctionRouteSelector routeSelector;
    private final ManagedFunctionRouteSource routeSource;
    private final List<LocalFunctionExecutor> localExecutors;
    private final Map<ManagedFunctionTransport, RemoteFunctionInvoker> remoteInvokers;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;
    private final Clock clock;
    private final AsyncInvocationSupport asyncSupport;
    private final ManagedFunctionRouteBindingService bindingService;
    private final ManagedFunctionBoundInvocationService boundInvocation;
    private final List<ManagedFunctionOwnedAsyncAuthority> ownedAsyncAuthorities;

    public ManagedFunctionService(
            FunctionDefinitionRegistry registry,
            ManagedFunctionRouteSelector routeSelector,
            ManagedFunctionRouteSource routeSource,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            Clock clock,
            AsyncInvocationSupport asyncSupport
    ) {
        this(registry, routeSelector, routeSource, localExecutors, remoteInvokers, envelopeCodec, clock, asyncSupport, null, null);
    }

    public ManagedFunctionService(FunctionDefinitionRegistry registry, ManagedFunctionRouteSelector routeSelector,
            ManagedFunctionRouteSource routeSource, List<LocalFunctionExecutor> localExecutors, List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec, Clock clock, AsyncInvocationSupport asyncSupport,
            ManagedFunctionRouteBindingService bindingService, ManagedFunctionBoundInvocationService boundInvocation) {
        this(registry, routeSelector, routeSource, localExecutors, remoteInvokers, envelopeCodec, clock, asyncSupport,
                bindingService, boundInvocation, List.of());
    }

    public ManagedFunctionService(FunctionDefinitionRegistry registry, ManagedFunctionRouteSelector routeSelector,
            ManagedFunctionRouteSource routeSource, List<LocalFunctionExecutor> localExecutors, List<RemoteFunctionInvoker> remoteInvokers,
            ManagedFunctionEnvelopeCodec envelopeCodec, Clock clock, AsyncInvocationSupport asyncSupport,
            ManagedFunctionRouteBindingService bindingService, ManagedFunctionBoundInvocationService boundInvocation,
            List<ManagedFunctionOwnedAsyncAuthority> ownedAsyncAuthorities) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.routeSelector = Objects.requireNonNull(routeSelector, "routeSelector must not be null");
        this.routeSource = Objects.requireNonNull(routeSource, "routeSource must not be null");
        this.localExecutors = List.copyOf(Objects.requireNonNull(localExecutors, "localExecutors must not be null"));
        this.remoteInvokers = Objects.requireNonNull(remoteInvokers, "remoteInvokers must not be null").stream()
                .collect(Collectors.toUnmodifiableMap(RemoteFunctionInvoker::transport, Function.identity()));
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.asyncSupport = asyncSupport;
        this.bindingService = bindingService;
        this.boundInvocation = boundInvocation;
        this.ownedAsyncAuthorities = List.copyOf(ownedAsyncAuthorities);
    }

    public ManagedFunctionInvokeResult invoke(ManagedFunctionInvokeCommand command) {
        return invoke(command, null);
    }

    public ManagedFunctionInvokeResult invoke(ManagedFunctionInvokeCommand command, LocalFunctionExecutor.Origin origin) {
        return invokeCurrent(command, null, null, null, null, origin, null);
    }

    /** Internal application owner must commit an exclusive, current parent invocation before remote handoff. */
    public ManagedFunctionInvokeResult invokeOwnedAsync(ManagedFunctionInvokeCommand command, ManagedFunctionOwnedAsyncAuthority.Proof proof) {
        if (command.invocationMode() != InvocationMode.ASYNC) throw permanentFailure("MODE_NOT_ALLOWED", "owned invocation must be async");
        var matches = ownedAsyncAuthorities.stream().filter(authority -> authority.supports(proof)).toList();
        if (matches.size() != 1) throw permanentFailure("OWNED_ASYNC_AUTHORITY_REQUIRED", "exact invocation owner is unavailable");
        return invokeCurrent(command, null, null, null, null, null, () -> matches.getFirst().claim(command, proof));
    }

    /** Preserves a prepared target after validating it against the command App's current route. */
    public ManagedFunctionInvokeResult invokeSelected(ManagedFunctionInvokeCommand command,
            ManagedFunctionTargetSnapshot expectedTarget) {
        return invokeCurrent(command, Objects.requireNonNull(expectedTarget, "expectedTarget must not be null"), null, null, null, null, null);
    }

    /** Called by the owning native service after its durable one-time claim. The original window is never restarted at transport time. */
    public ManagedFunctionNativeDispatchResult invokeNative(ManagedFunctionInvokeCommand command,
            ManagedFunctionNativeInvocationRepository.Fact original,ManagedFunctionEnvelopeCodec.Writeback writeback) {
        var call=Objects.requireNonNull(original).call(); Objects.requireNonNull(command);
        if(!call.functionCode().equals(command.functionCode()) || !call.callIdentity().equals(command.invocationCode())
                || !call.jobId().toString().equals(command.jobId()) || !call.tenantId().toString().equals(command.tenantId())
                || !call.sourceAppId().toString().equals(command.appId()) || call.target().invocationMode()!=command.invocationMode()
                || (command.invocationMode()==InvocationMode.ASYNC)!=(writeback!=null))
            throw permanentFailure("NATIVE_ORIGIN_MISMATCH","native invocation does not match its original source");
        var observed=new java.util.concurrent.atomic.AtomicReference<ManagedFunctionInvocationOutcome>();
        var result=invokeCurrent(command,call.target(),writeback,call,observed::set,null,null);
        return ManagedFunctionNativeDispatchResult.observed(result,observed.get());
    }

    private ManagedFunctionInvokeResult invokeCurrent(ManagedFunctionInvokeCommand command,
            ManagedFunctionTargetSnapshot expectedTarget,ManagedFunctionEnvelopeCodec.Writeback nativeWriteback,ManagedFunctionNativeCall nativeCall,
            java.util.function.Consumer<ManagedFunctionInvocationOutcome> observation, LocalFunctionExecutor.Origin origin,
            Supplier<AsyncJobInvocationLease> ownerAdmission) {
        Objects.requireNonNull(command, "command must not be null");
        FunctionDefinition definition = registry.find(command.functionCode())
                .orElseThrow(() -> permanentFailure("UNKNOWN_FUNCTION", "unknown functionCode: " + command.functionCode()));
        if (definition.requiresBoundBearerGrant()) {
            throw permanentFailure("BOUND_AUTHORITY_REQUIRED", "managed function requires an owned bound invocation");
        }
        if (!definition.allowedModes().contains(command.invocationMode())) {
            throw permanentFailure("MODE_NOT_ALLOWED", "invocationMode is not allowed for " + command.functionCode());
        }
        if(nativeCall!=null && (!nativeCall.deadline().isAfter(clock.instant()) || nativeCall.issuedAt().isAfter(clock.instant())
                || nativeCall.deadline().isAfter(nativeCall.issuedAt().plus(definition.timeout()))))
            throw permanentFailure("NATIVE_WINDOW_INVALID","native invocation exceeds the original permitted window");
        envelopeCodec.payloadValidator().validateInput(definition, command.input());

        String invocationCode = command.invocationCode() == null || command.invocationCode().isBlank()
                ? "inv-" + UUID.randomUUID()
                : command.invocationCode();
        List<ManagedFunctionTargetSnapshot> targets =
                routeSource.targetSnapshots(resolveAppId(command), command.functionCode());
        ManagedFunctionTargetSnapshot target;
        if (expectedTarget == null) {
            target = routeSelector.select(command.functionCode(), invocationCode, command.invocationMode(), targets).primary();
        } else {
            if (expectedTarget.invocationMode() != command.invocationMode()) {
                throw permanentFailure("TARGET_MODE_MISMATCH", "prepared target invocationMode does not match");
            }
            if (targets == null || !expectedTarget.enabled() || expectedTarget.weight() <= 0
                    || targets.stream().filter(candidate -> candidate.code().equals(expectedTarget.code())).count() != 1
                    || targets.stream().noneMatch(expectedTarget::equals)) {
                throw permanentFailure("TARGET_CHANGED", "prepared target is not current for the invocation App");
            }
            target = expectedTarget;
        }
        if (!definition.allowedTransports().contains(target.transport())) {
            throw permanentFailure("TRANSPORT_NOT_ALLOWED", "transport is not allowed for " + command.functionCode());
        }

        long startedNanos = System.nanoTime();
        try {
            ManagedFunctionInvokeResult result = command.invocationMode() == InvocationMode.ASYNC
                    ? invokeAsync(command, definition, target, invocationCode, nativeWriteback, nativeCall, observation, origin, ownerAdmission)
                    : invokeSync(command, definition, target, invocationCode, nativeCall, observation, origin);
            logInvocationCompleted(command, target, result, startedNanos);
            return result;
        } catch (RuntimeException exception) {
            log.warn(
                    "managedFunctionInvoked functionCode={} invocationMode={} transport={} targetCode={} tenantId={} appId={} jobId={} status=FAILED errorType={} durationMs={} traceId={}",
                    command.functionCode(),
                    command.invocationMode(),
                    target.transport(),
                    target.code(),
                    command.tenantId(),
                    resolveAppId(command),
                    command.jobId(),
                    exception.getClass().getSimpleName(),
                    durationMs(startedNanos),
                    command.traceId()
            );
            throw exception;
        }
    }

    private static void logInvocationCompleted(
            ManagedFunctionInvokeCommand command,
            ManagedFunctionTargetSnapshot target,
            ManagedFunctionInvokeResult result,
            long startedNanos
    ) {
        if (result.executionStatus().name().equals("FAILED")) {
            log.warn(
                    "managedFunctionInvoked functionCode={} invocationMode={} transport={} targetCode={} tenantId={} appId={} jobId={} status={} errorCode={} runtimeRequestId={} durationMs={} traceId={}",
                    command.functionCode(),
                    command.invocationMode(),
                    target.transport(),
                    target.code(),
                    command.tenantId(),
                    resolveAppId(command),
                    command.jobId(),
                    result.executionStatus(),
                    result.error() == null ? null : result.error().code(),
                    result.runtimeRequestId(),
                    durationMs(startedNanos),
                    command.traceId()
            );
            return;
        }
        log.info(
                "managedFunctionInvoked functionCode={} invocationMode={} transport={} targetCode={} tenantId={} appId={} jobId={} status={} runtimeRequestId={} durationMs={} traceId={}",
                command.functionCode(),
                command.invocationMode(),
                target.transport(),
                target.code(),
                command.tenantId(),
                resolveAppId(command),
                command.jobId(),
                result.executionStatus(),
                result.runtimeRequestId(),
                durationMs(startedNanos),
                command.traceId()
        );
    }

    private static long durationMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    private ManagedFunctionInvokeResult invokeSync(
            ManagedFunctionInvokeCommand command,
            FunctionDefinition definition,
            ManagedFunctionTargetSnapshot target,
            String invocationCode,
            ManagedFunctionNativeCall nativeCall,
            java.util.function.Consumer<ManagedFunctionInvocationOutcome> observation,
            LocalFunctionExecutor.Origin origin
    ) {
        if (target.transport() == ManagedFunctionTransport.LOCAL) {
            if (origin != null && bindingService != null && boundInvocation != null) {
                var binding = bindingService.bind(ManagedFunctionRouteReference.app(resolveAppId(command)), command.functionCode(), invocationCode);
                if (!target.equals(binding.target())) throw permanentFailure("TARGET_CHANGED", "selected LOCAL target changed before binding");
                return boundInvocation.invoke(binding, command, io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty(), origin);
            }
            Map<String, Object> output = localExecutor(command.functionCode()).execute(new LocalFunctionExecutor.Invocation(command, target, null, origin));
            return complete(definition, output, "local-" + invocationCode);
        }
        RemoteFunctionInvoker invoker = remoteInvoker(target.transport());
        Instant issuedAt = nativeCall==null?Instant.now(clock):nativeCall.issuedAt();
        Instant expiresAt = nativeCall==null?issuedAt.plus(definition.timeout()):nativeCall.deadline();
        byte[] envelope = envelopeCodec.encodeInvocationBytes(
                command.functionCode(),
                invocationCode,
                InvocationMode.SYNC,
                requireJobId(command.jobId()),
                command.tenantId(),
                command.appId(),
                command.traceId(),
                issuedAt,
                expiresAt,
                command.input(),
                null
        );
        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target,
                envelope,
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());
        if(observation!=null) observation.accept(outcome);
        return switch (outcome) {
            case ManagedFunctionInvocationOutcome.Completed completed -> {
                if (completed.result().executionStatus().name().equals("COMPLETED")) {
                    yield complete(definition, completed.result().output(), completed.result().runtimeRequestId());
                }
                yield completed.result();
            }
            case ManagedFunctionInvocationOutcome.Rejected rejected -> ManagedFunctionInvokeResult.failed(
                    new ManagedFunctionInvokeResult.ManagedFunctionError(rejected.code(), rejected.message(), false),
                    null
            );
            case ManagedFunctionInvocationOutcome.AcceptanceUnknown unknown -> ManagedFunctionInvokeResult.failed(
                    new ManagedFunctionInvokeResult.ManagedFunctionError(
                            "ACCEPTANCE_UNKNOWN", unknown.message(), true),
                    null
            );
            case ManagedFunctionInvocationOutcome.Accepted accepted -> ManagedFunctionInvokeResult.failed(
                    new ManagedFunctionInvokeResult.ManagedFunctionError(
                            "UNEXPECTED_ACCEPTED", "SYNC invocation must not return ACCEPTED", false),
                    accepted.providerRequestId()
            );
        };
    }

    private ManagedFunctionInvokeResult invokeAsync(
            ManagedFunctionInvokeCommand command,
            FunctionDefinition definition,
            ManagedFunctionTargetSnapshot target,
            String invocationCode,
            ManagedFunctionEnvelopeCodec.Writeback nativeWriteback,
            ManagedFunctionNativeCall nativeCall,
            java.util.function.Consumer<ManagedFunctionInvocationOutcome> observation,
            LocalFunctionExecutor.Origin origin,
            Supplier<AsyncJobInvocationLease> ownerAdmission
    ) {
        requireJobId(command.jobId());
        if (asyncSupport == null && nativeWriteback == null) {
            throw permanentFailure("ASYNC_UNSUPPORTED", "async support is not configured");
        }
        if (target.transport() == ManagedFunctionTransport.LOCAL) {
            if (ownerAdmission != null) throw permanentFailure("TRANSPORT_NOT_ALLOWED", "owned async invocation requires remote transport");
            if (nativeWriteback != null) return complete(definition, localExecutor(command.functionCode()).execute(new LocalFunctionExecutor.Invocation(command, target, null, origin)), "local-native-" + invocationCode);
            asyncSupport.executeLocalAsync(command, definition, () ->
                    localExecutor(command.functionCode()).execute(new LocalFunctionExecutor.Invocation(command, target, null, origin)));
            return ManagedFunctionInvokeResult.accepted("local-async-" + invocationCode);
        }
        // Resolve the real transport before committing an owner's one-time publication.
        RemoteFunctionInvoker invoker = remoteInvoker(target.transport());
        ManagedFunctionEnvelopeCodec.Writeback writeback = ownerAdmission != null
                ? asyncSupport.createOwnedWriteback(command, ownerAdmission)
                : nativeWriteback == null ? asyncSupport.createWriteback(command) : nativeWriteback;
        Instant issuedAt = nativeCall == null ? clock.instant() : nativeCall.issuedAt();
        Instant expiresAt = nativeCall == null ? issuedAt.plus(definition.timeout()) : nativeCall.deadline();
        if (ownerAdmission != null && writeback.expiresAt().isBefore(expiresAt)) expiresAt = writeback.expiresAt();
        if (!expiresAt.isAfter(issuedAt)) throw permanentFailure("ASYNC_WINDOW_INVALID", "async invocation has expired");
        byte[] envelope = envelopeCodec.encodeInvocationBytes(
                command.functionCode(),
                invocationCode,
                InvocationMode.ASYNC,
                command.jobId(),
                command.tenantId(),
                command.appId(),
                command.traceId(),
                issuedAt,
                expiresAt,
                command.input(),
                writeback
        );
        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target, envelope, true, io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());
        if(observation!=null) observation.accept(outcome);
        return switch (outcome) {
            case ManagedFunctionInvocationOutcome.Accepted accepted ->
                    ManagedFunctionInvokeResult.accepted(accepted.providerRequestId());
            case ManagedFunctionInvocationOutcome.Completed completed -> {
                if (completed.result().executionStatus() == io.saasforge.managedfunction.domain.ExecutionStatus.COMPLETED) {
                    yield complete(definition, completed.result().output(), completed.result().runtimeRequestId());
                }
                yield completed.result();
            }
            case ManagedFunctionInvocationOutcome.Rejected rejected -> ManagedFunctionInvokeResult.failed(
                    new ManagedFunctionInvokeResult.ManagedFunctionError(rejected.code(), rejected.message(), false),
                    null
            );
            case ManagedFunctionInvocationOutcome.AcceptanceUnknown unknown -> ManagedFunctionInvokeResult.failed(
                    new ManagedFunctionInvokeResult.ManagedFunctionError(
                            "ACCEPTANCE_UNKNOWN", unknown.message(), true),
                    null
            );
        };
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

    private static String requireJobId(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            throw permanentFailure("JOB_ID_REQUIRED", "jobId is required");
        }
        return jobId;
    }

    private static long resolveAppId(ManagedFunctionInvokeCommand command) {
        if (command.appId() == null || command.appId().isBlank()) {
            throw permanentFailure("APP_ID_REQUIRED", "appId is required for managed function invocation");
        }
        try {
            long appId = Long.parseLong(command.appId());
            if (appId <= 0) {
                throw permanentFailure("APP_ID_REQUIRED", "appId must be positive for managed function invocation");
            }
            return appId;
        } catch (NumberFormatException exception) {
            throw permanentFailure("APP_ID_INVALID", "appId must be a positive integer");
        }
    }

    private static IllegalArgumentException permanentFailure(String code, String message) {
        return new IllegalArgumentException(code + ": " + message);
    }

    public interface AsyncInvocationSupport {
        ManagedFunctionEnvelopeCodec.Writeback createWriteback(ManagedFunctionInvokeCommand command);

        default ManagedFunctionEnvelopeCodec.Writeback createOwnedWriteback(ManagedFunctionInvokeCommand command,
                Supplier<AsyncJobInvocationLease> ownerAdmission) {
            throw new IllegalStateException("owned async writeback is not configured");
        }

        void executeLocalAsync(
                ManagedFunctionInvokeCommand command,
                FunctionDefinition definition,
                java.util.concurrent.Callable<Map<String, Object>> task
        );
    }
}
