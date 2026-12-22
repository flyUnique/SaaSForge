package io.saasforge.sandbox.application.management;

import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxQueryService;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

public class SandboxManagementQueryService {

    private final SandboxInstanceRepository instances;
    private final SandboxProcessRepository processes;
    private final SandboxEventRepository events;
    private final SandboxOperationRepository operations;
    private final SandboxGateway gateway;

    public SandboxManagementQueryService(
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxEventRepository events,
            SandboxOperationRepository operations,
            SandboxGateway gateway
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
    }

    public SandboxManagementPage<SandboxManagementView> list(SandboxManagementQuery query) {
        SandboxManagementQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        List<SandboxInstance> rows = instances.findPage(
                requiredQuery.scope(),
                requiredQuery.status(),
                requiredQuery.providerCode(),
                requiredQuery.ownerType(),
                requiredQuery.ownerRef(),
                requiredQuery.createdBefore(),
                requiredQuery.idBefore(),
                requiredQuery.limit() + 1);
        boolean hasMore = rows.size() > requiredQuery.limit();
        List<SandboxManagementView> items = rows.stream()
                .limit(requiredQuery.limit())
                .map(SandboxManagementView::from)
                .toList();
        String nextCursor = hasMore && !items.isEmpty()
                ? SandboxManagementQuery.cursor(items.getLast().createdAt(), items.getLast().sandboxId())
                : null;
        return new SandboxManagementPage<>(items, nextCursor);
    }

    public SandboxManagementView get(SandboxRuntimeScope scope, Long sandboxId) {
        return SandboxManagementView.from(requireInstance(scope, sandboxId));
    }

    public SandboxManagementPage<SandboxManagementView.Process> processes(
            SandboxRuntimeScope scope,
            Long sandboxId,
            int limit
    ) {
        requireInstance(scope, sandboxId);
        int normalizedLimit = normalizeLimit(limit);
        List<SandboxManagementView.Process> items = processes.findBySandboxId(scope, sandboxId, normalizedLimit)
                .stream()
                .map(SandboxManagementView.Process::from)
                .toList();
        return new SandboxManagementPage<>(items, null);
    }

    public SandboxManagementPage<SandboxManagementView.Process> processes(
            SandboxRuntimeScope scope, Long sandboxId, String cursor, int limit) {
        requireInstance(scope, sandboxId);
        int pageSize = normalizeLimit(limit);
        var rows = processes.findPageBySandboxId(scope, sandboxId, parseCursor(cursor), pageSize + 1);
        var items = rows.stream().limit(pageSize).map(SandboxManagementView.Process::from).toList();
        return new SandboxManagementPage<>(items, rows.size() > pageSize
                ? items.getLast().processId().toString() : null);
    }

    public SandboxManagementPage<SandboxOperationView> operations(
            SandboxRuntimeScope scope, Long sandboxId, String cursor, int limit) {
        requireInstance(scope, sandboxId);
        int pageSize = normalizeLimit(limit);
        var rows = operations.findPageBySandboxId(scope, sandboxId, parseCursor(cursor), pageSize + 1);
        var items = rows.stream().limit(pageSize).map(SandboxQueryService::toView).toList();
        return new SandboxManagementPage<>(items, rows.size() > pageSize
                ? items.getLast().operationId().toString() : null);
    }

    private static Long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return requirePositive(Long.valueOf(cursor), "cursor");
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("cursor must be a positive integer", exception);
        }
    }

    public SandboxManagementPage<SandboxManagementView.Event> events(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long afterSequence,
            int limit
    ) {
        requireInstance(scope, sandboxId);
        long sequenceCursor = afterSequence == null ? 0L : afterSequence;
        if (sequenceCursor < 0) {
            throw new IllegalArgumentException("afterSequence must not be negative");
        }
        int normalizedLimit = normalizeLimit(limit);
        var rows = events.findBySandboxIdAfterSequence(
                        scope,
                        sandboxId,
                        sequenceCursor,
                        normalizedLimit + 1);
        List<SandboxManagementView.Event> items = rows.stream().limit(normalizedLimit)
                .map(SandboxManagementView.Event::from)
                .toList();
        return new SandboxManagementPage<>(items, rows.size() > normalizedLimit
                ? Long.toString(items.getLast().sequence()) : null);
    }

    @Transactional
    public SandboxManagementView terminate(
            SandboxRuntimeScope scope,
            SandboxActorRef actor,
            Long sandboxId,
            Long expectedVersionNo,
            String reason,
            String idempotencyKey
    ) {
        SandboxInstance instance = requireInstanceForUpdate(scope, sandboxId);
        requireExpectedVersion(expectedVersionNo, instance.versionNo(), "Sandbox instance version changed");
        gateway.requestTerminate(new RequestSandboxTerminateCommand(
                scope,
                actor,
                sandboxId,
                reason,
                idempotencyKey));
        return SandboxManagementView.from(requireInstance(scope, sandboxId));
    }

    @Transactional
    public SandboxOperationView reconcile(
            SandboxRuntimeScope scope,
            SandboxActorRef actor,
            Long sandboxId,
            Long operationId,
            Long expectedVersionNo
    ) {
        requireInstance(scope, sandboxId);
        SandboxOperation operation = operations.findByIdForUpdate(scope, operationId)
                .filter(candidate -> candidate.sandboxId().equals(sandboxId))
                .orElseThrow(() -> notFound("SANDBOX_OPERATION_NOT_FOUND", "Sandbox operation was not found"));
        requireExpectedVersion(expectedVersionNo, operation.versionNo(), "Sandbox operation version changed");
        return gateway.reconcile(new ReconcileSandboxOperationCommand(scope, actor, operationId));
    }

    private SandboxInstance requireInstance(SandboxRuntimeScope scope, Long sandboxId) {
        return instances.findById(
                        Objects.requireNonNull(scope, "scope must not be null"),
                        requirePositive(sandboxId, "sandboxId"))
                .orElseThrow(() -> notFound("SANDBOX_INSTANCE_NOT_FOUND", "Sandbox instance was not found"));
    }

    private SandboxInstance requireInstanceForUpdate(SandboxRuntimeScope scope, Long sandboxId) {
        return instances.findByIdForUpdate(Objects.requireNonNull(scope), requirePositive(sandboxId, "sandboxId"))
                .orElseThrow(() -> notFound("SANDBOX_INSTANCE_NOT_FOUND", "Sandbox instance was not found"));
    }

    private static int normalizeLimit(int limit) {
        if (limit <= 0 || limit > SandboxManagementQuery.MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + SandboxManagementQuery.MAX_LIMIT);
        }
        return limit;
    }

    private static void requireExpectedVersion(Long expectedVersionNo, long actualVersionNo, String message) {
        if (expectedVersionNo == null || expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        if (expectedVersionNo != actualVersionNo) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_VERSION_CONFLICT",
                    SandboxErrorCategory.PERMANENT,
                    message,
                    false));
        }
    }

    private static SandboxException notFound(String code, String message) {
        return new SandboxException(new SandboxError(code, SandboxErrorCategory.PERMANENT, message, false));
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
