package io.saasforge.sandbox.application.management;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.SandboxQueryService;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Authenticated management bridge. Provider identifiers and credentials never come from Web commands. */
public class SandboxInteractionService {
    private final SandboxInstanceRepository instances;
    private final SandboxProcessRepository processes;
    private final SandboxOperationRepository operations;
    private final SandboxGateway gateway;
    private final SandboxProviderRequestCodec codec;

    public SandboxInteractionService(SandboxInstanceRepository instances, SandboxProcessRepository processes,
            SandboxOperationRepository operations, SandboxGateway gateway, SandboxProviderRequestCodec codec) {
        this.instances = Objects.requireNonNull(instances);
        this.processes = Objects.requireNonNull(processes);
        this.operations = Objects.requireNonNull(operations);
        this.gateway = Objects.requireNonNull(gateway);
        this.codec = Objects.requireNonNull(codec);
    }

    @Transactional
    public SandboxManagementView create(SecurityContext context, SandboxInteractionRequests.Create request) {
        var scope = authorize(context, true);
        Objects.requireNonNull(request);
        var created = gateway.create(new CreateSandboxCommand(scope, actor(context), "SYS_USER",
                context.actor().actorId().toString(), request.templateCode(), request.templateVersion(),
                request.profileCode(), request.profileVersion(), request.providerRouteCode(), request.providerRouteVersion(),
                key(request.idempotencyKey())));
        return SandboxManagementView.from(instance(scope, created.sandboxId()));
    }

    @Transactional
    public SandboxManagementView lifecycle(SecurityContext context, Long sandboxId, SandboxInteractionRequests.Lifecycle request) {
        var scope = authorize(context, true);
        Objects.requireNonNull(request);
        var instance = instances.findByIdForUpdate(scope, positive(sandboxId)).orElseThrow(SandboxInteractionService::notFound);
        if (request.expectedVersionNo() == null || request.expectedVersionNo() < 0) {
            throw new IllegalArgumentException("expectedVersionNo is required");
        }
        String key = key(request.idempotencyKey());
        if (operations.findByIdempotencyKey(scope, sandboxId, key).isEmpty()
                && request.expectedVersionNo() != instance.versionNo()) {
            throw failure("SANDBOX_VERSION_CONFLICT", "Sandbox instance version changed");
        }
        switch (Objects.requireNonNull(request.action(), "action is required")) {
            case PAUSE -> gateway.pause(new PauseSandboxCommand(scope, actor(context), sandboxId, key));
            case RESUME -> gateway.resume(new ResumeSandboxCommand(scope, actor(context), sandboxId, key));
            case RENEW -> gateway.renew(new RenewSandboxCommand(scope, actor(context), sandboxId,
                    positive(request.ttlSeconds()), key));
        }
        return SandboxManagementView.from(instance(scope, sandboxId));
    }

    @Transactional
    public SandboxManagementView.Process startProcess(SecurityContext context, Long sandboxId, SandboxInteractionRequests.StartProcess request) {
        var scope = authorize(context, true);
        Objects.requireNonNull(request);
        requireInteractiveSubmission(scope, sandboxId, request.idempotencyKey());
        if (request.args() == null || request.args().size() > 256 || request.args().stream()
                .anyMatch(value -> value == null || value.length() > 16384)) {
            throw new IllegalArgumentException("process arguments exceed the supported bound");
        }
        var started = gateway.startProcess(new StartSandboxProcessCommand(scope, actor(context), sandboxId,
                request.executable(), request.args(), path(request.cwd()), Map.of(),
                new SandboxProviderRequests.SandboxProcessLimits(request.cpuCount(),
                        Math.multiplyExact(request.memoryMib(), 1024 * 1024), request.outputBytes(),
                        Duration.ofSeconds(request.timeoutSeconds())), key(request.idempotencyKey()), request.pty()));
        return SandboxManagementView.Process.from(process(scope, sandboxId, started.processId()));
    }

    @Transactional
    public SandboxOperationView process(SecurityContext context, Long sandboxId, Long processId, SandboxInteractionRequests.Process request) {
        var scope = authorize(context, true);
        var instance = instance(scope, sandboxId);
        var process = process(scope, sandboxId, processId);
        var reference = new SandboxProviderRequests.SandboxProviderProcessReference(process.providerProcessId()
                .orElseThrow(() -> failure("SANDBOX_PROCESS_NOT_READY", "Process has no confirmed provider identity yet")));
        var target = reference(instance);
        var action = Objects.requireNonNull(request.action(), "action is required");
        SandboxProviderRequests.SandboxProviderRequest command = switch (action) {
            case OUTPUT -> new SandboxProviderRequests.SandboxProcessAttachRequest(target, processId, reference,
                    request.cursor() == null ? "0:0" : request.cursor(), integer(request.maxBytes(), 65536));
            case INPUT -> {
                byte[] input = bytes(request.inputBase64(), 65536);
                String startJson = operations.findTypedRequestJson(scope, process.operationId()).orElseThrow(SandboxInteractionService::notFound);
                var start = (SandboxProviderRequests.SandboxProcessStartRequest) codec.decode(SandboxOperationType.PROCESS_START, startJson);
                yield new SandboxProviderRequests.SandboxProcessInputRequest(target, processId, reference, input,
                        offset(request.inputOffset()), SandboxContentDigests.sha256(input), false, start.pty());
            }
            case CLOSE_INPUT -> new SandboxProviderRequests.SandboxProcessCloseInputRequest(target, processId, reference);
            case SIGNAL -> new SandboxProviderRequests.SandboxProcessSignalRequest(target, processId, reference, request.signal());
            case RESIZE -> new SandboxProviderRequests.SandboxProcessResizeRequest(target, processId, reference,
                    integer(request.columns(), 80), integer(request.rows(), 24));
            case KILL -> new SandboxProviderRequests.SandboxProcessKillRequest(target, processId, reference);
            case INSPECT -> new SandboxProviderRequests.SandboxProcessInspectRequest(target, processId, reference);
        };
        SandboxOperationType type = switch (action) {
            case OUTPUT -> SandboxOperationType.PROCESS_ATTACH;
            case INPUT -> SandboxOperationType.PROCESS_INPUT;
            case CLOSE_INPUT -> SandboxOperationType.PROCESS_CLOSE_INPUT;
            case SIGNAL -> SandboxOperationType.PROCESS_SIGNAL;
            case RESIZE -> SandboxOperationType.PROCESS_RESIZE;
            case KILL -> SandboxOperationType.PROCESS_KILL;
            case INSPECT -> SandboxOperationType.PROCESS_INSPECT;
        };
        return operate(context, sandboxId, type, command, request.idempotencyKey());
    }

    @Transactional
    public SandboxOperationView file(SecurityContext context, Long sandboxId, SandboxInteractionRequests.File request) {
        var scope = authorize(context, true);
        var target = reference(instance(scope, sandboxId));
        var path = path(request.path());
        var action = Objects.requireNonNull(request.action(), "action is required");
        SandboxProviderRequests.SandboxProviderRequest command = switch (action) {
            case LIST -> new SandboxProviderRequests.SandboxFileListRequest(target, path, 100);
            case STAT -> new SandboxProviderRequests.SandboxFileStatRequest(target, path);
            case READ -> new SandboxProviderRequests.SandboxFileReadRequest(target, path, offset(request.offset()), integer(request.maxBytes(), 65536));
            case WRITE -> {
                byte[] data = bytes(request.bytesBase64(), SandboxProviderRequests.MAX_CHUNK_BYTES);
                boolean last = !Boolean.FALSE.equals(request.finalChunk());
                String digest = request.finalDigest();
                if (last && offset(request.offset()) == 0 && digest == null) {
                    digest = SandboxContentDigests.sha256(data);
                }
                yield new SandboxProviderRequests.SandboxFileWriteRequest(target, path, data, offset(request.offset()),
                        SandboxContentDigests.sha256(data), last, digest);
            }
            case MKDIR -> new SandboxProviderRequests.SandboxFileMkdirRequest(target, path, Boolean.TRUE.equals(request.recursive()));
            case MOVE -> new SandboxProviderRequests.SandboxFileMoveRequest(target, path, path(request.targetPath()), false);
            case REMOVE -> new SandboxProviderRequests.SandboxFileRemoveRequest(target, path, Boolean.TRUE.equals(request.recursive()));
        };
        return operate(context, sandboxId, SandboxOperationType.valueOf("FILE_" + action.name()), command, request.idempotencyKey());
    }

    @Transactional
    public SandboxOperationView port(SecurityContext context, Long sandboxId, SandboxInteractionRequests.Port request) {
        var scope = authorize(context, true);
        var instance = instance(scope, sandboxId);
        var action = Objects.requireNonNull(request.action(), "action is required");
        SandboxProviderRequests.SandboxProviderRequest command = switch (action) {
            case EXPOSE -> {
                String protocol = request.protocol() == null ? "http" : request.protocol();
                if (!List.of("http", "https").contains(protocol)) {
                    throw new IllegalArgumentException("console HTTP debugging supports http and https leases");
                }
                yield new SandboxProviderRequests.SandboxPortExposeRequest(
                        new SandboxProviderRequests.SandboxProviderPortTarget(reference(instance), integer(request.port(), 0), protocol),
                        new SandboxProviderRequests.SandboxPortPolicy(false, Duration.ofSeconds(
                                request.ttlSeconds() == null ? 600 : request.ttlSeconds()), List.of()));
            }
            case RESOLVE -> new SandboxProviderRequests.SandboxPortResolveRequest(lease(request.leaseId()));
            case REVOKE -> new SandboxProviderRequests.SandboxPortRevokeRequest(lease(request.leaseId()));
            case REQUEST -> new SandboxPortHttpRequest(lease(request.leaseId()), request.method(), request.pathWithQuery(),
                    request.headers() == null ? Map.of() : request.headers(), bytes(request.bodyBase64() == null ? "" : request.bodyBase64(), 65536),
                    integer(request.maxResponseBytes(), 65536));
        };
        return operate(context, sandboxId, SandboxOperationType.valueOf("PORT_" + action.name()), command, request.idempotencyKey());
    }

    public SandboxOperationView operation(SecurityContext context, Long sandboxId, Long operationId) {
        var scope = authorize(context, false);
        return SandboxQueryService.toView(operation(scope, sandboxId, operationId));
    }

    public Result result(SecurityContext context, Long sandboxId, Long operationId) {
        var scope = authorize(context, true);
        var operation = operation(scope, sandboxId, operationId);
        SandboxOperationResultView result = operation.status() == SandboxOperationStatus.SUCCEEDED
                ? gateway.operationResult(new QuerySandboxOperationResultCommand(scope, actor(context), operationId)) : null;
        return new Result(SandboxQueryService.toView(operation), result);
    }

    public record Result(SandboxOperationView operation, SandboxOperationResultView result) { }

    private SandboxOperationView operate(SecurityContext context, Long sandboxId, SandboxOperationType type,
            SandboxProviderRequests.SandboxProviderRequest request, String key) {
        var scope = new SandboxRuntimeScope(context.tenantId(), context.appId());
        requireInteractiveSubmission(scope, sandboxId, key);
        return gateway.operate(new SandboxOperationCommand(scope,
                actor(context), sandboxId, type, request, key(key)));
    }

    private void requireInteractiveSubmission(SandboxRuntimeScope scope, Long sandboxId, String idempotencyKey) {
        String identity = key(idempotencyKey);
        var current = instances.findByIdForUpdate(scope, positive(sandboxId)).orElseThrow(SandboxInteractionService::notFound);
        // Hold the instance lock through gateway submission. Existing identities still go through
        // gateway type/digest validation, but need no fresh execution when the instance is paused.
        if (operations.findByIdempotencyKey(scope, sandboxId, identity).isEmpty()) {
            requireRunning(current);
        }
    }

    private SandboxOperation operation(SandboxRuntimeScope scope, Long sandboxId, Long operationId) {
        instance(scope, sandboxId);
        return operations.findById(scope, positive(operationId)).filter(value -> value.sandboxId().equals(sandboxId))
                .orElseThrow(SandboxInteractionService::notFound);
    }

    private SandboxProcess process(SandboxRuntimeScope scope, Long sandboxId, Long processId) {
        return processes.findById(scope, positive(processId)).filter(value -> value.sandboxId().equals(sandboxId))
                .orElseThrow(SandboxInteractionService::notFound);
    }

    private SandboxInstance instance(SandboxRuntimeScope scope, Long sandboxId) {
        return instances.findById(scope, positive(sandboxId)).orElseThrow(SandboxInteractionService::notFound);
    }

    private static SandboxRuntimeScope authorize(SecurityContext context, boolean operate) {
        Objects.requireNonNull(context, "trusted security context is required");
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || context.sessionId() == null || context.sessionId() <= 0
                || !context.hasPermission(operate ? "sandbox:instance:operate" : "sandbox:instance:read")
                || !context.hasDataScope("sandbox:instance", DataScopeType.ALL)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "SANDBOX_ACCESS_DENIED", "Sandbox access is not authorized");
        }
        return new SandboxRuntimeScope(context.tenantId(), context.appId());
    }

    private static SandboxActorRef actor(SecurityContext context) {
        return new SandboxActorRef(context.actor().actorType().name(), context.actor().actorId());
    }

    private static SandboxProviderRequests.SandboxProviderInstanceReference reference(SandboxInstance instance) {
        return instance.providerInstanceReference().orElseThrow(() -> failure("SANDBOX_NOT_READY", "Sandbox has no active provider identity"));
    }

    private static void requireRunning(SandboxInstance instance) {
        if (instance.status() != SandboxInstanceStatus.RUNNING) {
            throw failure("SANDBOX_NOT_RUNNING", "Sandbox must be running before submitting interactive actions");
        }
    }

    private static SandboxProviderRequests.SandboxWorkspacePath path(String path) { return new SandboxProviderRequests.SandboxWorkspacePath(path); }
    private static SandboxProviderRequests.SandboxPortLeaseReference lease(String lease) { return new SandboxProviderRequests.SandboxPortLeaseReference(lease); }
    private static int integer(Integer value, int fallback) { return value == null ? fallback : value; }
    private static long offset(Long value) { return value == null ? 0 : value; }
    private static Long positive(Long value) {
        if (value == null || value <= 0) { throw new IllegalArgumentException("identifier or duration must be positive"); }
        return value;
    }
    private static String key(String key) {
        if (key == null || key.isBlank() || key.length() > 200 || key.chars().anyMatch(c -> c < 32)) {
            throw new IllegalArgumentException("a bounded idempotencyKey is required");
        }
        return key;
    }
    private static byte[] bytes(String value, int limit) {
        if (value == null || value.length() > ((limit + 2) / 3) * 4) { throw new IllegalArgumentException("binary request exceeds the limit"); }
        byte[] decoded;
        try { decoded = Base64.getDecoder().decode(value); }
        catch (IllegalArgumentException failure) { throw new IllegalArgumentException("binary request must be base64"); }
        if (decoded.length > limit) { throw new IllegalArgumentException("binary request exceeds the limit"); }
        return decoded;
    }
    private static SandboxException notFound() { return failure("SANDBOX_RESOURCE_NOT_FOUND", "Sandbox resource was not found"); }
    private static SandboxException failure(String code, String message) {
        return new SandboxException(new SandboxError(code, SandboxErrorCategory.PERMANENT, message, false));
    }
}
