package io.saasforge.sandbox.application.management;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository.SandboxEventRecord;

import java.time.Instant;
import java.util.Objects;

public record SandboxManagementView(
        Long sandboxId,
        SandboxRuntimeScope scope,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String templateDigest,
        String profileCode,
        int profileVersion,
        String profileDigest,
        String providerCode,
        String protocolVersion,
        String providerRouteDigest,
        SandboxInstanceStatus status,
        long fencingToken,
        long versionNo,
        Instant expiresAt,
        Instant providerSessionExpiresAt,
        Instant createdAt,
        Instant updatedAt
) {

    public SandboxManagementView {
        sandboxId = positive(sandboxId, "sandboxId");
        Objects.requireNonNull(scope, "scope must not be null");
        ownerType = nonBlank(ownerType, "ownerType");
        ownerRef = nonBlank(ownerRef, "ownerRef");
        templateCode = nonBlank(templateCode, "templateCode");
        positive(templateVersion, "templateVersion");
        templateDigest = digest(templateDigest, "templateDigest");
        profileCode = nonBlank(profileCode, "profileCode");
        positive(profileVersion, "profileVersion");
        profileDigest = digest(profileDigest, "profileDigest");
        providerCode = nonBlank(providerCode, "providerCode");
        protocolVersion = nonBlank(protocolVersion, "protocolVersion");
        providerRouteDigest = digest(providerRouteDigest, "providerRouteDigest");
        Objects.requireNonNull(status, "status must not be null");
        if (fencingToken < 0 || versionNo < 0) {
            throw new IllegalArgumentException("fencingToken and versionNo must be non-negative");
        }
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public static SandboxManagementView from(SandboxInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        return new SandboxManagementView(
                instance.id(),
                instance.scope(),
                instance.ownerType(),
                instance.ownerRef(),
                instance.templateCode(),
                instance.templateVersion(),
                instance.templateDigest(),
                instance.profileCode(),
                instance.profileVersion(),
                instance.profileDigest(),
                instance.providerCode(),
                instance.protocolVersion(),
                instance.providerRouteDigest(),
                instance.status(),
                instance.fencingToken(),
                instance.versionNo(),
                instance.expiresAt(),
                instance.providerSessionExpiresAt().orElse(null),
                instance.createdAt(),
                instance.updatedAt());
    }

    public record Process(
            Long processId,
            Long sandboxId,
            Long operationId,
            SandboxProcessStatus status,
            Integer exitCode,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        public Process {
            processId = positive(processId, "processId");
            sandboxId = positive(sandboxId, "sandboxId");
            operationId = positive(operationId, "operationId");
            Objects.requireNonNull(status, "status must not be null");
            if (versionNo < 0) {
                throw new IllegalArgumentException("versionNo must be non-negative");
            }
            Objects.requireNonNull(createdAt, "createdAt must not be null");
            Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        }

        public static Process from(SandboxProcess process) {
            Objects.requireNonNull(process, "process must not be null");
            return new Process(
                    process.id(),
                    process.sandboxId(),
                    process.operationId(),
                    process.status(),
                    process.exitCode().orElse(null),
                    process.versionNo(),
                    process.createdAt(),
                    process.updatedAt());
        }
    }

    public record Event(
            Long eventId,
            Long sandboxId,
            Long operationId,
            long sequence,
            String providerEventId,
            SandboxOperationType operationType,
            String eventDigest,
            String payloadJson,
            Instant createdAt
    ) {

        public Event {
            eventId = positive(eventId, "eventId");
            sandboxId = positive(sandboxId, "sandboxId");
            if (operationId != null) {
                operationId = positive(operationId, "operationId");
            }
            positive(sequence, "sequence");
            providerEventId = nonBlank(providerEventId, "providerEventId");
            Objects.requireNonNull(operationType, "operationType must not be null");
            eventDigest = digest(eventDigest, "eventDigest");
            Objects.requireNonNull(payloadJson, "payloadJson must not be null");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
        }

        public static Event from(SandboxEventRecord record) {
            Objects.requireNonNull(record, "record must not be null");
            return new Event(
                    record.id(),
                    record.sandboxId(),
                    record.operationId(),
                    record.sequence(),
                    record.providerEventId(),
                    record.operationType(),
                    record.canonicalEventDigest(),
                    record.payloadJson(),
                    record.createdAt());
        }
    }

    private static Long positive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static void positive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
