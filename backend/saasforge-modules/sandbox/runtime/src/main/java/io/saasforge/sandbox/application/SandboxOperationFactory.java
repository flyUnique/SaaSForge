package io.saasforge.sandbox.application;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public final class SandboxOperationFactory {

    private final Supplier<Long> idSupplier;
    private final SandboxProviderRequestCodec requestCodec;
    private final Clock clock;
    private static final ObjectMapper CREATION_IDENTITY_MAPPER = new tools.jackson.databind.json.JsonMapper();

    public SandboxOperationFactory(Supplier<Long> idSupplier, ObjectMapper objectMapper, Clock clock) {
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.requestCodec = new SandboxProviderRequestCodec(Objects.requireNonNull(
                objectMapper,
                "objectMapper must not be null"
        ));
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public SandboxOperationFactory(Supplier<Long> idSupplier, SandboxProviderRequestCodec requestCodec, Clock clock) {
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.requestCodec = Objects.requireNonNull(requestCodec, "requestCodec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public Long nextId() {
        Long id = idSupplier.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("sandbox id supplier returned an invalid id");
        }
        return id;
    }

    public SandboxOperationDraft createOperation(
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType type,
            SandboxProviderRequest request,
            String idempotencyKey
    ) {
        return createOperation(scope, sandboxId, type, request, idempotencyKey, clock.instant());
    }

    public SandboxOperationDraft createOperation(SandboxRuntimeScope scope, Long sandboxId,
            SandboxOperationType type, SandboxProviderRequest request, String idempotencyKey, Instant requestedAt) {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(request, "request must not be null");
        String requestJson = requestCodec.encode(type, request);
        String digest = sha256(requestJson);
        SandboxOperation operation = SandboxOperation.pending(
                nextId(),
                scope,
                sandboxId,
                type,
                digest,
                idempotencyKey,
                Objects.requireNonNull(requestedAt, "requestedAt must not be null")
        );
        return new SandboxOperationDraft(operation, requestJson);
    }

    public SandboxOperationDraft createCreateOperation(CreateSandboxCommand command, SandboxInstance instance) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(instance, "instance must not be null");
        SandboxOperationDraft draft = createOperation(
                command.scope(),
                instance.id(),
                SandboxOperationType.SANDBOX_CREATE,
                new SandboxCreateProviderRequest(
                        instance.id(),
                        instance.templateDigest(),
                        instance.profileDigest(),
                        Duration.between(instance.createdAt(), instance.expiresAt()),
                        SandboxExecutionPolicy.fromSnapshot(instance.providerRouteSnapshot())
                ),
                command.idempotencyKey()
        );
        draft.operation().recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin(
                command.actor().actorType(), command.actor().actorId(), command.actor().executionReference(), "SANDBOX_CREATE"));
        return draft;
    }

    public String creationRequestDigest(CreateSandboxCommand command) {
        return creationIdentityDigest(command);
    }

    public static String creationIdentityDigest(CreateSandboxCommand command) {
        try {
            // Hash the caller's immutable selection, not newly allocated IDs or relative expiry timestamps.
            return sha256(CREATION_IDENTITY_MAPPER.writeValueAsString(command));
        } catch (tools.jackson.core.JacksonException exception) {
            throw new IllegalArgumentException("sandbox creation command cannot be encoded", exception);
        }
    }

    public SandboxOperationDraft createOperation(SandboxOperationCommand command) {
        SandboxOperationDraft draft = createOperation(
                command.scope(),
                command.sandboxId(),
                command.operationType(),
                command.request(),
                command.idempotencyKey()
        );
        draft.operation().recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin(
                command.actor().actorType(), command.actor().actorId(), command.actor().executionReference(),
                command.operationType().name()));
        return draft;
    }

    public SandboxProviderRequest decodeRequest(SandboxOperationType type, String json) {
        return requestCodec.decode(type, json);
    }

    public void requireSameRequest(SandboxOperation existing, SandboxOperationType type, SandboxProviderRequest request) {
        if (existing.operationType() != type || !existing.canonicalRequestDigest().equals(sha256(requestCodec.encode(type, request)))) {
            throw new io.saasforge.sandbox.core.runtime.SandboxProtocolException(
                    "sandbox operation idempotency key has a different request");
        }
    }

    private static String sha256(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }
}
