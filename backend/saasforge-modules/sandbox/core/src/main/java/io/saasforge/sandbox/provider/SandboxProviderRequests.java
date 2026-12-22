package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SandboxProviderRequests {

    public static final int MAX_LIST_ITEMS = 256;
    public static final int MAX_ARGUMENTS = 256;
    public static final int MAX_ENVIRONMENT_ENTRIES = 256;
    public static final int MAX_CHUNK_BYTES = 1024 * 1024;

    private SandboxProviderRequests() {
    }

    public interface SandboxProviderRequest {
    }

    public record SandboxProviderInstanceReference(String value) {

        public SandboxProviderInstanceReference {
            value = requireText(value, "provider instance reference");
        }
    }

    public record SandboxProviderProcessReference(String value) {

        public SandboxProviderProcessReference {
            value = requireText(value, "provider process reference");
        }
    }

    public record SandboxProviderSnapshotReference(String value) {

        public SandboxProviderSnapshotReference {
            value = requireText(value, "provider snapshot reference");
        }
    }

    public record SandboxPortLeaseReference(String value) {

        public SandboxPortLeaseReference {
            value = requireText(value, "port lease reference");
        }

        public String leaseId() {
            return value;
        }
    }

    public record SandboxWorkspacePath(String value) {

        public SandboxWorkspacePath {
            value = requireText(value, "workspace path").replace('\\', '/');
            if (value.startsWith("/") || value.matches("^[A-Za-z]:.*")) {
                throw new IllegalArgumentException("workspace path must be relative");
            }
            if (value.length() > 4096) {
                throw new IllegalArgumentException("workspace path exceeds the limit");
            }
            for (String segment : value.split("/", -1)) {
                if (segment.isEmpty() || (segment.equals(".") && !value.equals(".")) || segment.equals("..")) {
                    throw new IllegalArgumentException("workspace path is not canonical");
                }
            }
        }
    }

    public record SandboxProviderPortTarget(
            SandboxProviderInstanceReference instance,
            int port,
            String protocol
    ) {

        public SandboxProviderPortTarget {
            Objects.requireNonNull(instance, "instance must not be null");
            if (port <= 0 || port > 65535) {
                throw new IllegalArgumentException("port must be valid");
            }
            protocol = requireText(protocol, "protocol");
        }
    }

    public record SandboxPortPolicy(
            boolean publicAccess,
            Duration capabilityTtl,
            List<String> allowedCidrs
    ) {

        public SandboxPortPolicy(boolean publicAccess, int ttlSeconds) {
            this(publicAccess, Duration.ofSeconds(ttlSeconds), List.of());
        }

        public SandboxPortPolicy {
            Objects.requireNonNull(capabilityTtl, "capabilityTtl must not be null");
            if (capabilityTtl.isZero()
                    || capabilityTtl.isNegative()
                    || capabilityTtl.compareTo(Duration.ofHours(24)) > 0) {
                throw new IllegalArgumentException("capabilityTtl is outside the allowed range");
            }
            allowedCidrs = immutableNonBlankList(allowedCidrs, MAX_LIST_ITEMS, "allowedCidrs");
        }

        public int ttlSeconds() {
            return Math.toIntExact(capabilityTtl.toSeconds());
        }
    }

    public record SandboxSnapshotRequest(boolean includeMemory, String label) {

        public SandboxSnapshotRequest {
            label = requireText(label, "snapshot label");
        }
    }

    public record SandboxProcessLimits(
            int cpuCount,
            long memoryBytes,
            long outputBytes,
            Duration wallClockTimeout
    ) {

        public SandboxProcessLimits {
            if (cpuCount <= 0 || cpuCount > 1024 || memoryBytes <= 0 || outputBytes <= 0) {
                throw new IllegalArgumentException("process limits must be positive and bounded");
            }
            Objects.requireNonNull(wallClockTimeout, "wallClockTimeout must not be null");
            if (wallClockTimeout.isZero()
                    || wallClockTimeout.isNegative()
                    || wallClockTimeout.compareTo(Duration.ofDays(30)) > 0) {
                throw new IllegalArgumentException("wallClockTimeout is outside the allowed range");
            }
        }
    }

    public record SandboxProviderInstanceSelector(
            Long logicalSandboxId,
            Optional<SandboxProviderInstanceReference> expectedReference,
            String providerScopeTag,
            Optional<SandboxProviderResourceAttempt> resourceAttempt
    ) {

        public SandboxProviderInstanceSelector {
            logicalSandboxId = requirePositive(logicalSandboxId, "logicalSandboxId");
            expectedReference = expectedReference == null ? Optional.empty() : expectedReference;
            providerScopeTag = requireText(providerScopeTag, "providerScopeTag");
            resourceAttempt = resourceAttempt == null ? Optional.empty() : resourceAttempt;
            if (expectedReference.isEmpty() && resourceAttempt.isEmpty()) {
                throw new IllegalArgumentException("selector requires a provider reference or resource attempt");
            }
        }

        public Optional<SandboxProviderInstanceReference> providerInstanceReference() {
            return expectedReference;
        }

        public boolean requiresResourceAttempt() {
            return resourceAttempt.isPresent() && (expectedReference.isEmpty()
                    || resourceAttempt.orElseThrow().kind() == SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT);
        }
    }

    public record SandboxCreateProviderRequest(
            Long sandboxId,
            String templateDigest,
            String profileDigest,
            Duration ttl,
            SandboxExecutionPolicy executionPolicy
    ) implements SandboxProviderRequest {

        public SandboxCreateProviderRequest(Long sandboxId, String templateDigest, String profileDigest, Duration ttl) {
            this(sandboxId, templateDigest, profileDigest, ttl, SandboxExecutionPolicy.restricted());
        }

        public SandboxCreateProviderRequest {
            sandboxId = requirePositive(sandboxId, "sandboxId");
            templateDigest = requireDigest(templateDigest, "templateDigest");
            profileDigest = requireDigest(profileDigest, "profileDigest");
            ttl = boundedDuration(ttl, "ttl");
            executionPolicy = executionPolicy == null ? SandboxExecutionPolicy.restricted() : executionPolicy;
        }
    }

    public record SandboxInspectProviderRequest(
            SandboxProviderInstanceReference instance
    ) implements SandboxProviderRequest {

        public SandboxInspectProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
        }
    }

    public record SandboxConnectProviderRequest(
            SandboxProviderInstanceReference instance
    ) implements SandboxProviderRequest {

        public SandboxConnectProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
        }
    }

    public record SandboxRenewProviderRequest(
            SandboxProviderInstanceReference instance,
            Instant expiresAt
    ) implements SandboxProviderRequest {

        public SandboxRenewProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }
    }

    public record SandboxPauseProviderRequest(
            SandboxProviderInstanceReference instance
    ) implements SandboxProviderRequest {

        public SandboxPauseProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
        }
    }

    public record SandboxResumeProviderRequest(
            SandboxProviderInstanceReference instance,
            Optional<SandboxProviderSnapshotReference> snapshot
    ) implements SandboxProviderRequest {

        public SandboxResumeProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            snapshot = snapshot == null ? Optional.empty() : snapshot;
        }
    }

    public record SandboxKillProviderRequest(
            SandboxProviderInstanceReference instance
    ) implements SandboxProviderRequest {

        public SandboxKillProviderRequest {
            Objects.requireNonNull(instance, "instance must not be null");
        }
    }

    public record SandboxProviderListRequest(
            List<SandboxProviderInstanceSelector> selectors,
            int limit
    ) implements SandboxProviderRequest {

        public SandboxProviderListRequest {
            Objects.requireNonNull(selectors, "selectors must not be null");
            if (selectors.isEmpty() || selectors.size() > MAX_LIST_ITEMS || limit <= 0 || limit > MAX_LIST_ITEMS) {
                throw new IllegalArgumentException("provider selectors and limit must be nonempty and bounded");
            }
            selectors = List.copyOf(selectors);
            Set<Long> logicalIds = new HashSet<>();
            if (selectors.stream().anyMatch(selector -> !logicalIds.add(selector.logicalSandboxId()))) {
                throw new IllegalArgumentException("provider selectors contain duplicate logical sandbox IDs");
            }
        }

        public SandboxProviderListRequest(List<SandboxProviderInstanceSelector> selectors) {
            this(selectors, selectors == null ? 0 : selectors.size());
        }

        public List<SandboxProviderInstanceView> validateResult(List<SandboxProviderInstanceView> result) {
            Objects.requireNonNull(result, "result must not be null");
            if (result.size() > limit || result.size() > selectors.size()) {
                throw new SandboxProtocolException("provider list result exceeds the requested limit");
            }
            Map<Long, SandboxProviderInstanceSelector> allowed = selectors.stream()
                    .collect(java.util.stream.Collectors.toUnmodifiableMap(
                            SandboxProviderInstanceSelector::logicalSandboxId,
                            selector -> selector
                    ));
            Set<Long> seen = new HashSet<>();
            for (SandboxProviderInstanceView view : result) {
                SandboxProviderInstanceSelector selector = allowed.get(view.logicalSandboxId());
                if (selector == null || !seen.add(view.logicalSandboxId())) {
                    throw new SandboxProtocolException("provider list result contains an unexpected sandbox");
                }
                if (!selector.providerScopeTag().equals(view.providerScopeTag())) {
                    throw new SandboxProtocolException("provider list result contains a different scope tag");
                }
                if (selector.expectedReference().isPresent()
                        && !selector.expectedReference().orElseThrow().equals(view.reference())) {
                    throw new SandboxProtocolException("provider list result contains a different provider reference");
                }
                if (selector.requiresResourceAttempt()
                        && !selector.resourceAttempt().equals(view.resourceAttempt())) {
                    throw new SandboxProtocolException("provider list result contains a different resource attempt");
                }
            }
            return List.copyOf(result);
        }
    }

    public record SandboxProcessStartRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            String executable,
            List<String> args,
            SandboxWorkspacePath cwd,
            Map<String, String> environmentLiterals,
            SandboxProcessLimits limits,
            boolean pty
    ) implements SandboxProviderRequest {

        public SandboxProcessStartRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            executable = requireText(executable, "executable");
            args = immutableList(args, MAX_ARGUMENTS, "args");
            Objects.requireNonNull(cwd, "cwd must not be null");
            environmentLiterals = immutableStringMap(environmentLiterals, MAX_ENVIRONMENT_ENTRIES, "environmentLiterals");
            Objects.requireNonNull(limits, "limits must not be null");
        }

        public Long processId() {
            return logicalProcessId;
        }

        @Override
        public String toString() {
            return "SandboxProcessStartRequest[instance=" + instance
                    + ", logicalProcessId=" + logicalProcessId
                    + ", executable=" + executable
                    + ", args=[REDACTED], cwd=" + cwd
                    + ", environmentLiterals=[REDACTED]"
                    + ", limits=" + limits
                    + ", pty=" + pty + "]";
        }
    }

    public record SandboxProcessListRequest(
            SandboxProviderInstanceReference instance,
            int limit
    ) implements SandboxProviderRequest {

        public SandboxProcessListRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            limit = boundedLimit(limit);
        }

        public List<SandboxProviderProcessView> validateResult(List<SandboxProviderProcessView> result) {
            Objects.requireNonNull(result, "result must not be null");
            if (result.size() > limit) {
                throw new SandboxProtocolException("provider process list result exceeds the requested limit");
            }
            Set<Long> seen = new HashSet<>();
            for (SandboxProviderProcessView view : result) {
                Objects.requireNonNull(view, "result must not contain null");
                if (!seen.add(view.processId())) {
                    throw new SandboxProtocolException("provider process list result contains a duplicate process");
                }
            }
            return List.copyOf(result);
        }
    }

    public record SandboxProcessInspectRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process
    ) implements SandboxProviderRequest {

        public SandboxProcessInspectRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxProcessAttachRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process,
            String cursor,
            int maxBytes
    ) implements SandboxProviderRequest {

        public SandboxProcessAttachRequest(SandboxProviderInstanceReference instance, Long logicalProcessId,
                SandboxProviderProcessReference process) {
            this(instance, logicalProcessId, process, "0:0", 65536);
        }

        public SandboxProcessAttachRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
            cursor = SandboxOutputCursor.parse(cursor).encode();
            if (maxBytes < 1 || maxBytes > 65536) {
                throw new IllegalArgumentException("process output read must be between 1 and 65536 bytes");
            }
        }

        public Long processId() {
            return logicalProcessId;
        }

        public SandboxProviderViews.SandboxProcessAttachment validateResult(
                SandboxProviderViews.SandboxProcessAttachment result) {
            Objects.requireNonNull(result, "process output result must not be null");
            if (!logicalProcessId.equals(result.processId())
                    || result.stdout().length + result.stderr().length > maxBytes) {
                throw new SandboxProtocolException("provider process output exceeds the requested identity or limit");
            }
            SandboxOutputCursor before = SandboxOutputCursor.parse(cursor);
            SandboxOutputCursor after = SandboxOutputCursor.parse(result.nextCursor());
            if (after.stdoutOffset() < before.stdoutOffset() || after.stderrOffset() < before.stderrOffset()) {
                throw new SandboxProtocolException("provider process output cursor must not move backwards");
            }
            if (!result.gap() && (after.stdoutOffset() - before.stdoutOffset() != result.stdout().length
                    || after.stderrOffset() - before.stderrOffset() != result.stderr().length)) {
                throw new SandboxProtocolException("provider process output cursor does not match returned bytes");
            }
            return result;
        }
    }

    public record SandboxProcessInputRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process,
            byte[] bytes,
            long offset,
            String chunkDigest,
            boolean finalChunk,
            boolean pty
    ) implements SandboxProviderRequest {

        public SandboxProcessInputRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
            bytes = boundedBytes(bytes);
            if (offset < 0) {
                throw new IllegalArgumentException("offset must be non-negative");
            }
            chunkDigest = requireDigest(chunkDigest, "chunkDigest");
        }

        public Long processId() {
            return logicalProcessId;
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public String toString() {
            return "SandboxProcessInputRequest[instance=" + instance + ", process=" + process
                    + ", bytes=[REDACTED], offset=" + offset
                    + ", chunkDigest=" + chunkDigest
                    + ", finalChunk=" + finalChunk
                    + ", pty=" + pty + "]";
        }
    }

    public record SandboxProcessCloseInputRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process
    ) implements SandboxProviderRequest {

        public SandboxProcessCloseInputRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxProcessSignalRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process,
            String signal
    ) implements SandboxProviderRequest {

        public SandboxProcessSignalRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
            signal = requireText(signal, "signal");
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxProcessResizeRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process,
            int columns,
            int rows
    ) implements SandboxProviderRequest {

        public SandboxProcessResizeRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
            if (columns <= 0 || columns > 1000 || rows <= 0 || rows > 1000) {
                throw new IllegalArgumentException("PTY dimensions must be positive and bounded");
            }
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxProcessWaitRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process,
            Duration timeout
    ) implements SandboxProviderRequest {

        public SandboxProcessWaitRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
            timeout = boundedDuration(timeout, "timeout");
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxProcessKillRequest(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process
    ) implements SandboxProviderRequest {

        public SandboxProcessKillRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            logicalProcessId = requirePositive(logicalProcessId, "logicalProcessId");
            Objects.requireNonNull(process, "process must not be null");
        }

        public Long processId() {
            return logicalProcessId;
        }
    }

    public record SandboxFileStatRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path
    ) implements SandboxProviderRequest {

        public SandboxFileStatRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
        }
    }

    public record SandboxFileReadRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            long offset,
            int maximumBytes
    ) implements SandboxProviderRequest {

        public SandboxFileReadRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
            if (offset < 0 || maximumBytes <= 0 || maximumBytes > MAX_CHUNK_BYTES) {
                throw new IllegalArgumentException("file read offset or maximumBytes is invalid");
            }
        }

        public int maxBytes() {
            return maximumBytes;
        }
    }

    public record SandboxFileWriteRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            byte[] bytes,
            long offset,
            String chunkDigest,
            boolean finalChunk,
            String wholeFileDigest
    ) implements SandboxProviderRequest {

        public SandboxFileWriteRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
            Objects.requireNonNull(bytes, "bytes must not be null");
            if (bytes.length == 0) {
                if (offset != 0 || !finalChunk) {
                    throw new IllegalArgumentException("empty file write must be a final chunk at offset zero");
                }
                bytes = bytes.clone();
            } else {
                bytes = boundedBytes(bytes);
            }
            if (offset < 0) {
                throw new IllegalArgumentException("offset must be non-negative");
            }
            chunkDigest = requireDigest(chunkDigest, "chunkDigest");
            if (finalChunk) {
                wholeFileDigest = requireDigest(wholeFileDigest, "wholeFileDigest");
            } else if (wholeFileDigest != null) {
                throw new IllegalArgumentException("wholeFileDigest is valid only for final chunk");
            }
        }

        public String fileDigest() {
            return wholeFileDigest;
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public String toString() {
            return "SandboxFileWriteRequest[instance=" + instance + ", path=" + path
                    + ", bytes=[REDACTED], offset=" + offset
                    + ", chunkDigest=" + chunkDigest
                    + ", finalChunk=" + finalChunk
                    + ", wholeFileDigest=" + wholeFileDigest + "]";
        }
    }

    public record SandboxFileMkdirRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            boolean createParents
    ) implements SandboxProviderRequest {

        public SandboxFileMkdirRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
        }
    }

    public record SandboxFileListRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            int limit
    ) implements SandboxProviderRequest {

        public SandboxFileListRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
            limit = boundedLimit(limit);
        }

        public List<SandboxFileEntry> validateResult(List<SandboxFileEntry> result) {
            Objects.requireNonNull(result, "result must not be null");
            if (result.size() > limit) {
                throw new SandboxProtocolException("provider file list result exceeds the requested limit");
            }
            result.forEach(view -> Objects.requireNonNull(view, "result must not contain null"));
            return List.copyOf(result);
        }
    }

    public record SandboxFileMoveRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath source,
            SandboxWorkspacePath target,
            boolean replaceExisting
    ) implements SandboxProviderRequest {

        public SandboxFileMoveRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(source, "source must not be null");
            Objects.requireNonNull(target, "target must not be null");
        }
    }

    public record SandboxFileRemoveRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            boolean recursive
    ) implements SandboxProviderRequest {

        public SandboxFileRemoveRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
        }
    }

    public enum SandboxFileWatchAction {
        CREATE,
        POLL,
        CLOSE
    }

    public record SandboxFileWatchRequest(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path,
            boolean recursive,
            SandboxFileWatchAction action,
            Optional<String> watchId,
            long afterSequence,
            Duration waitTimeout
    ) implements SandboxProviderRequest {

        public SandboxFileWatchRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(path, "path must not be null");
            Objects.requireNonNull(action, "watch action must not be null");
            watchId = watchId == null ? Optional.empty() : watchId.map(value -> requireText(value, "watchId"));
            Objects.requireNonNull(waitTimeout, "watch waitTimeout must not be null");
            if (afterSequence < 0) {
                throw new IllegalArgumentException("watch afterSequence must be non-negative");
            }
            if (waitTimeout.isNegative() || waitTimeout.compareTo(Duration.ofSeconds(30)) > 0) {
                throw new IllegalArgumentException("watch waitTimeout is outside the allowed range");
            }
            if (action == SandboxFileWatchAction.CREATE
                    && (watchId.isPresent() || afterSequence != 0 || !waitTimeout.isZero())) {
                throw new IllegalArgumentException("CREATE watch must not carry a cursor");
            }
            if (action != SandboxFileWatchAction.CREATE && watchId.isEmpty()) {
                throw new IllegalArgumentException("POLL and CLOSE watch actions require watchId");
            }
            if (action == SandboxFileWatchAction.CLOSE && (afterSequence != 0 || !waitTimeout.isZero())) {
                throw new IllegalArgumentException("CLOSE watch must not carry a cursor");
            }
        }
    }

    public record SandboxPortExposeRequest(
            SandboxProviderPortTarget target,
            SandboxPortPolicy policy
    ) implements SandboxProviderRequest {

        public SandboxPortExposeRequest {
            Objects.requireNonNull(target, "target must not be null");
            Objects.requireNonNull(policy, "policy must not be null");
        }

        public int port() {
            return target.port();
        }
    }

    public record SandboxPortResolveRequest(
            SandboxPortLeaseReference lease
    ) implements SandboxProviderRequest {

        public SandboxPortResolveRequest {
            Objects.requireNonNull(lease, "lease must not be null");
        }

        public String leaseId() {
            return lease.leaseId();
        }
    }

    public record SandboxPortRevokeRequest(
            SandboxPortLeaseReference lease
    ) implements SandboxProviderRequest {

        public SandboxPortRevokeRequest {
            Objects.requireNonNull(lease, "lease must not be null");
        }
    }

    public record SandboxSnapshotCreateRequest(
            SandboxProviderInstanceReference instance,
            SandboxSnapshotRequest snapshot
    ) implements SandboxProviderRequest {

        public SandboxSnapshotCreateRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }

        public String name() {
            return snapshot.label();
        }
    }

    public record SandboxSnapshotRestoreRequest(
            SandboxProviderInstanceReference instance,
            SandboxProviderSnapshotReference snapshot,
            boolean replaceInstance
    ) implements SandboxProviderRequest {

        public SandboxSnapshotRestoreRequest {
            Objects.requireNonNull(instance, "instance must not be null");
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }

        public boolean replacesProviderInstance() {
            return replaceInstance;
        }
    }

    public record SandboxUsageReadRequest(
            SandboxProviderInstanceReference instance
    ) implements SandboxProviderRequest {

        public SandboxUsageReadRequest {
            Objects.requireNonNull(instance, "instance must not be null");
        }
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static int boundedLimit(int value) {
        if (value <= 0 || value > MAX_LIST_ITEMS) {
            throw new IllegalArgumentException("limit must be positive and bounded");
        }
        return value;
    }

    private static Duration boundedDuration(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative() || value.compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalArgumentException(name + " is outside the allowed range");
        }
        return value;
    }

    private static byte[] boundedBytes(byte[] value) {
        byte[] source = Objects.requireNonNull(value, "bytes must not be null");
        if (source.length == 0 || source.length > MAX_CHUNK_BYTES) {
            throw new IllegalArgumentException("byte chunk must be nonempty and bounded");
        }
        return source.clone();
    }

    private static List<String> immutableList(List<String> values, int maximum, String name) {
        Objects.requireNonNull(values, name + " must not be null");
        if (values.size() > maximum) {
            throw new IllegalArgumentException(name + " exceeds the limit");
        }
        return List.copyOf(values);
    }

    private static List<String> immutableNonBlankList(List<String> values, int maximum, String name) {
        return immutableList(values, maximum, name).stream()
                .map(value -> requireText(value, name + " item"))
                .toList();
    }

    private static <T> Map<String, T> immutableMap(Map<String, T> values, int maximum, String name) {
        Objects.requireNonNull(values, name + " must not be null");
        if (values.size() > maximum) {
            throw new IllegalArgumentException(name + " exceeds the limit");
        }
        values.forEach((key, value) -> {
            requireText(key, name + " key");
            Objects.requireNonNull(value, name + " value must not be null");
        });
        return Map.copyOf(values);
    }

    private static Map<String, String> immutableStringMap(Map<String, String> values, int maximum, String name) {
        Map<String, String> result = immutableMap(values, maximum, name);
        result.forEach((key, value) -> requireText(value, name + " value"));
        return result;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }
}
