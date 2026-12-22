package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class SandboxProviderViews {

    private SandboxProviderViews() {
    }

    public record SandboxProviderInstanceView(
            Long logicalSandboxId,
            SandboxProviderInstanceReference reference,
            String providerScopeTag,
            SandboxInstanceStatus status,
            Optional<Instant> expiresAt,
            Optional<Instant> physicalExpiresAt,
            Optional<SandboxProviderResourceAttempt> resourceAttempt
    ) implements SandboxProviderResultPayload {

        public SandboxProviderInstanceView(
                Long logicalSandboxId,
                SandboxProviderInstanceReference reference,
                String providerScopeTag,
                SandboxInstanceStatus status
        ) {
            this(logicalSandboxId, reference, providerScopeTag, status,
                    Optional.empty(), Optional.empty(), Optional.empty());
        }

        public SandboxProviderInstanceView(
                Long logicalSandboxId,
                SandboxProviderInstanceReference reference,
                String providerScopeTag,
                SandboxInstanceStatus status,
                Optional<SandboxProviderResourceAttempt> resourceAttempt
        ) {
            this(logicalSandboxId, reference, providerScopeTag, status,
                    Optional.empty(), Optional.empty(), resourceAttempt);
        }

        public SandboxProviderInstanceView(
                Long logicalSandboxId,
                SandboxProviderInstanceReference reference,
                String providerScopeTag,
                SandboxInstanceStatus status,
                Optional<Instant> expiresAt,
                Optional<SandboxProviderResourceAttempt> resourceAttempt
        ) {
            this(logicalSandboxId, reference, providerScopeTag, status,
                    expiresAt, Optional.empty(), resourceAttempt);
        }

        public SandboxProviderInstanceView {
            logicalSandboxId = requirePositive(logicalSandboxId, "logicalSandboxId");
            Objects.requireNonNull(reference, "reference must not be null");
            if (providerScopeTag == null || providerScopeTag.isBlank()) {
                throw new IllegalArgumentException("providerScopeTag must not be blank");
            }
            Objects.requireNonNull(status, "status must not be null");
            expiresAt = expiresAt == null ? Optional.empty() : expiresAt;
            physicalExpiresAt = physicalExpiresAt == null ? Optional.empty() : physicalExpiresAt;
            resourceAttempt = resourceAttempt == null ? Optional.empty() : resourceAttempt;
        }
    }

    public record SandboxProviderProcessView(
            Long processId,
            String providerProcessId,
            String status,
            Integer exitCode
    ) implements SandboxProviderResultPayload {

        public SandboxProviderProcessView(Long processId, String providerProcessId, String status) {
            this(processId, providerProcessId, status, null);
        }

        public SandboxProviderProcessView {
            processId = requirePositive(processId, "processId");
            if (providerProcessId == null || providerProcessId.isBlank()) {
                throw new IllegalArgumentException("providerProcessId must not be blank");
            }
            if (status == null || status.isBlank()) {
                throw new IllegalArgumentException("status must not be blank");
            }
            if (SandboxProcessStatus.EXITED.name().equals(status) && exitCode == null) {
                throw new IllegalArgumentException("EXITED process requires exitCode");
            }
            if (exitCode != null && !SandboxProcessStatus.EXITED.name().equals(status)) {
                throw new IllegalArgumentException("exitCode is valid only for EXITED process");
            }
        }

        public SandboxProviderProcessReference processReference() {
            return new SandboxProviderProcessReference(providerProcessId);
        }
    }

    public record SandboxProcessAttachment(Long processId, boolean attached, byte[] stdout, byte[] stderr,
            String nextCursor, boolean eof, boolean truncated, boolean gap) implements SandboxProviderResultPayload {

        public SandboxProcessAttachment(Long processId, boolean attached) {
            this(processId, attached, new byte[0], new byte[0], "0:0", false, false, !attached);
        }

        public SandboxProcessAttachment(Long processId, boolean attached, byte[] stdout, byte[] stderr,
                String nextCursor, boolean eof, boolean truncated) {
            this(processId, attached, stdout, stderr, nextCursor, eof, truncated, false);
        }

        public SandboxProcessAttachment {
            processId = requirePositive(processId, "processId");
            stdout = Objects.requireNonNull(stdout, "stdout must not be null").clone();
            stderr = Objects.requireNonNull(stderr, "stderr must not be null").clone();
            if (stdout.length + stderr.length > 65536) {
                throw new IllegalArgumentException("process output chunk exceeds 65536 bytes");
            }
            nextCursor = SandboxOutputCursor.parse(nextCursor).encode();
            if (gap && eof) {
                throw new IllegalArgumentException("output with a gap cannot claim verified completion");
            }
        }

        @Override
        public byte[] stdout() { return stdout.clone(); }

        @Override
        public byte[] stderr() { return stderr.clone(); }
    }

    public record SandboxFileStat(
            SandboxWorkspacePath path,
            boolean directory,
            long sizeBytes,
            String digest
    ) implements SandboxProviderResultPayload {

        public SandboxFileStat {
            Objects.requireNonNull(path, "path must not be null");
            if (sizeBytes < 0) {
                throw new IllegalArgumentException("sizeBytes must be non-negative");
            }
            if (digest == null || !digest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("digest must be a sha256 digest");
            }
        }
    }

    public record SandboxFileReadResult(
            byte[] bytes,
            long offset,
            boolean eof,
            String chunkDigest
    ) implements SandboxProviderResultPayload {

        public SandboxFileReadResult {
            byte[] source = Objects.requireNonNull(bytes, "bytes must not be null");
            bytes = source.clone();
            if (offset < 0) {
                throw new IllegalArgumentException("offset must be non-negative");
            }
            if (chunkDigest == null || !chunkDigest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("chunkDigest must be a sha256 digest");
            }
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public record SandboxFileEntry(
            SandboxWorkspacePath path,
            boolean directory,
            long sizeBytes
    ) implements SandboxProviderResultPayload {

        public SandboxFileEntry {
            Objects.requireNonNull(path, "path must not be null");
            if (sizeBytes < 0) {
                throw new IllegalArgumentException("sizeBytes must be non-negative");
            }
        }
    }

    public record SandboxFileWatchEvent(
            long sequence,
            SandboxWorkspacePath path,
            String eventType,
            String digest,
            boolean gap,
            Instant occurredAt
    ) {

        public SandboxFileWatchEvent {
            if (sequence <= 0) {
                throw new IllegalArgumentException("watch event sequence must be positive");
            }
            Objects.requireNonNull(path, "watch event path must not be null");
            if (eventType == null || eventType.isBlank()) {
                throw new IllegalArgumentException("watch event type must not be blank");
            }
            if (digest == null || !digest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("watch event digest must be a sha256 digest");
            }
            Objects.requireNonNull(occurredAt, "watch event occurredAt must not be null");
        }
    }

    public record SandboxFileWatch(
            SandboxWorkspacePath path,
            String watchId,
            long sequence,
            boolean attached,
            boolean gap,
            List<SandboxFileWatchEvent> events
    ) implements SandboxProviderResultPayload {

        public SandboxFileWatch {
            Objects.requireNonNull(path, "path must not be null");
            if (watchId == null || watchId.isBlank()) {
                throw new IllegalArgumentException("watchId must not be blank");
            }
            if (sequence < 0) {
                throw new IllegalArgumentException("watch sequence must be non-negative");
            }
            events = events == null ? List.of() : List.copyOf(events);
            long previous = 0;
            for (SandboxFileWatchEvent event : events) {
                if (event.sequence() <= previous || event.sequence() > sequence) {
                    throw new IllegalArgumentException("watch events must be ordered within the cursor");
                }
                if (!path.value().equals(".") && !event.path().value().equals(path.value())
                        && !event.path().value().startsWith(path.value() + "/")) {
                    throw new IllegalArgumentException("watch event path must stay under the watched path");
                }
                if (event.gap() && !gap) {
                    throw new IllegalArgumentException("watch event gap must be reflected by the watch result");
                }
                previous = event.sequence();
            }
        }
    }

    public record SandboxPortLeaseView(
            String leaseId,
            int port,
            Instant expiresAt
    ) implements SandboxProviderResultPayload {

        public SandboxPortLeaseView {
            if (leaseId == null || leaseId.isBlank()) {
                throw new IllegalArgumentException("leaseId must not be blank");
            }
            if (port <= 0 || port > 65535) {
                throw new IllegalArgumentException("port must be valid");
            }
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }
    }

    public record SandboxProviderSnapshotView(
            Long snapshotId,
            String providerSnapshotId,
            String digest
    ) implements SandboxProviderResultPayload {

        public SandboxProviderSnapshotView {
            snapshotId = requirePositive(snapshotId, "snapshotId");
            if (providerSnapshotId == null || providerSnapshotId.isBlank()) {
                throw new IllegalArgumentException("providerSnapshotId must not be blank");
            }
            if (digest == null || !digest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("digest must be a sha256 digest");
            }
        }
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
