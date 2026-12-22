package io.saasforge.sandbox.application.management;

import java.util.List;
import java.util.Map;

/** Provider-neutral console commands. Scope, actor and provider identities are deliberately absent. */
public final class SandboxInteractionRequests {
    private SandboxInteractionRequests() { }

    public record Create(String templateCode, int templateVersion, String profileCode, int profileVersion,
            String providerRouteCode, int providerRouteVersion, String idempotencyKey) { }

    public enum LifecycleAction { PAUSE, RESUME, RENEW }
    public record Lifecycle(LifecycleAction action, Long expectedVersionNo, String idempotencyKey, Long ttlSeconds) { }

    public record StartProcess(String executable, List<String> args, String cwd, boolean pty,
            long timeoutSeconds, long outputBytes, long memoryMib, int cpuCount, String idempotencyKey) { }

    public enum ProcessAction { OUTPUT, INPUT, CLOSE_INPUT, SIGNAL, RESIZE, KILL, INSPECT }
    public record Process(ProcessAction action, String idempotencyKey, String cursor, Integer maxBytes,
            String inputBase64, Long inputOffset, Boolean pty, Integer columns, Integer rows, String signal) { }

    public enum FileAction { LIST, STAT, READ, WRITE, MKDIR, MOVE, REMOVE }
    public record File(FileAction action, String idempotencyKey, String path, String targetPath, Boolean recursive,
            Long offset, Integer maxBytes, String bytesBase64, Boolean finalChunk, String finalDigest) { }

    public enum PortAction { EXPOSE, RESOLVE, REVOKE, REQUEST }
    public record Port(PortAction action, String idempotencyKey, String leaseId, Integer port, String protocol,
            Long ttlSeconds, String method, String pathWithQuery, Map<String, String> headers, String bodyBase64,
            Integer maxResponseBytes) { }
}
