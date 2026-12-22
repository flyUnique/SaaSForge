package io.saasforge.sandbox.e2b;

import tools.jackson.databind.JsonNode;
import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import process.ProcessOuterClass;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A root-owned supervisor wraps the official Process API; callers never supply its environment or program. */
final class E2bGuardedProcessClient {
    private static final Map<String, String> TRUSTED_ENVIRONMENT = Map.of(
            "PATH", "/usr/local/bin:/usr/bin:/bin", "PYTHONNOUSERSITE", "1");
    private final E2bProcessConnectClient process;
    private final Clock clock;

    E2bGuardedProcessClient(E2bProcessConnectClient process, Clock clock) {
        this.process = process;
        this.clock = clock;
    }

    SandboxProviderProcessView start(E2bConnectRpcTransport.Endpoint endpoint, SandboxProcessStartRequest request,
                                    SandboxExecutionPolicy policy, Map<String, String> environment, Instant deadline) {
        E2bGuardBundle bundle = E2bGuardBundle.load();
        var configuration = new LinkedHashMap<String, Object>();
        configuration.put("processId", request.logicalProcessId().toString());
        configuration.put("executable", request.executable());
        configuration.put("args", request.args());
        configuration.put("cwd", E2bWorkspacePaths.absolute(request.cwd()));
        configuration.put("environment", environment);
        configuration.put("limits", Map.of("cpuCount", request.limits().cpuCount(),
                "memoryBytes", request.limits().memoryBytes(), "outputBytes", request.limits().outputBytes(),
                "wallClockTimeoutSeconds", request.limits().wallClockTimeout().toNanos() / 1_000_000_000d));
        configuration.put("networkAllowed", policy.networkAllowed());
        configuration.put("backgroundProcessAllowed", policy.backgroundProcessAllowed());
        configuration.put("pty", request.pty());
        configuration.put("columns", 80);
        configuration.put("rows", 24);
        var events = process.start(endpoint.asRoot(), "python3", List.of("-I", "-S", "-c", bundle.bootstrap()), "/",
                TRUSTED_ENVIRONMENT, false, 80, 24, request.logicalProcessId().toString(), true, deadline);
        int runnerPid = events.stream().map(ProcessOuterClass.StartResponse::getEvent)
                .filter(ProcessOuterClass.ProcessEvent::hasStart).findFirst()
                .orElseThrow(() -> new E2bDataPlaneException("E2B trusted supervisor failed to start", 0,
                        "template_dependency_missing", false)).getStart().getPid();
        process.sendInput(endpoint.asRoot(), runnerPid, bundle.command("start", configuration), false, deadline);
        return awaitReady(endpoint, request.logicalProcessId(), runnerPid, deadline);
    }

    SandboxProviderProcessView awaitReady(E2bConnectRpcTransport.Endpoint endpoint, Long logicalId,
                                         int runnerPid, Instant deadline) {
        for (int attempt = 0; attempt < 20 && clock.instant().isBefore(deadline); attempt++) {
            try {
                SandboxProviderProcessView view = inspect(endpoint, logicalId, runnerPid, deadline);
                if (!"STARTING".equals(view.status())) { return view; }
            } catch (E2bDataPlaneException exception) {
                if (!exception.safeCode().equals("sandbox_process_not_ready")) { throw exception; }
            }
            try { Thread.sleep(25); }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new E2bDataPlaneException("E2B process readiness check was interrupted", 0, "interrupted", true);
            }
        }
        throw new E2bDataPlaneException("E2B process readiness could not be confirmed", 0, "acceptance_unknown", true);
    }

    SandboxProviderProcessView inspect(E2bConnectRpcTransport.Endpoint endpoint, Long logicalId, int runnerPid,
                                       Instant deadline) {
        JsonNode result = control(endpoint, logicalId, runnerPid, "inspect", Map.of(), deadline, false);
        return view(logicalId, runnerPid, result);
    }

    SandboxProviderProcessView recover(E2bConnectRpcTransport.Endpoint endpoint, Long logicalId, Instant deadline) {
        JsonNode result;
        try {
            result = invokeControl(endpoint, Map.of("action", "recover", "processId", logicalId.toString()), deadline, false);
        } catch (E2bDataPlaneException exception) {
            if (List.of("sandbox_process_not_found", "sandbox_process_not_ready", "sandbox_process_state_unknown",
                    "protocol_error").contains(exception.safeCode())) {
                throw new E2bDataPlaneException("E2B process acceptance cannot be recovered from its trusted record",
                        0, "acceptance_unknown", true);
            }
            throw exception;
        }
        if (!result.path("runnerPid").canConvertToInt() || result.path("runnerPid").intValue() <= 0) {
            throw new E2bDataPlaneException("E2B recovery returned an invalid runner identity", 0, "protocol_error", true);
        }
        return view(logicalId, result.path("runnerPid").intValue(), result);
    }

    SandboxProviderProcessView awaitExit(E2bConnectRpcTransport.Endpoint endpoint, Long logicalId,
                                        int runnerPid, Instant deadline) {
        long maximumNanos = Math.max(0, java.time.Duration.between(clock.instant(), deadline).toNanos());
        long started = System.nanoTime();
        do {
            var view = inspect(endpoint, logicalId, runnerPid, deadline);
            if (view.status().equals("EXITED") || view.status().equals("FAILED")) { return view; }
            try { Thread.sleep(25); }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new E2bDataPlaneException("E2B process cleanup wait was interrupted", 0, "interrupted", true);
            }
        } while (System.nanoTime() - started < maximumNanos && clock.instant().isBefore(deadline));
        throw new E2bDataPlaneException("E2B process cleanup is not yet confirmed", 0, "acceptance_unknown", true);
    }

    private SandboxProviderProcessView view(Long logicalId, int runnerPid, JsonNode result) {
        String status = result.path("status").asText();
        if (!List.of("STARTING", "RUNNING", "EXITED", "FAILED").contains(status)) {
            throw new E2bDataPlaneException("E2B process supervisor returned an invalid status", 0, "protocol_error", false);
        }
        return new SandboxProviderProcessView(logicalId, Integer.toString(runnerPid), status,
                status.equals("EXITED") && result.path("exitCode").isIntegralNumber()
                        ? result.path("exitCode").intValue() : null);
    }

    SandboxProcessAttachment output(E2bConnectRpcTransport.Endpoint endpoint, SandboxProcessAttachRequest request,
                                    int runnerPid, Instant deadline) {
        JsonNode result = control(endpoint, request.logicalProcessId(), runnerPid, "output",
                Map.of("cursor", request.cursor(), "maxBytes", request.maxBytes()), deadline, false);
        return request.validateResult(new SandboxProcessAttachment(request.logicalProcessId(), true,
                Base64.getDecoder().decode(result.path("stdout").asText()),
                Base64.getDecoder().decode(result.path("stderr").asText()), result.path("nextCursor").asText(),
                result.path("eof").asBoolean(), result.path("truncated").asBoolean(), result.path("gap").asBoolean()));
    }

    JsonNode control(E2bConnectRpcTransport.Endpoint endpoint, Long logicalId, int runnerPid, String action,
                     Map<String, Object> arguments, Instant deadline, boolean mutating) {
        var request = new LinkedHashMap<String, Object>(arguments);
        request.put("action", action);
        request.put("processId", logicalId.toString());
        request.put("runnerPid", runnerPid);
        return invokeControl(endpoint, request, deadline, mutating);
    }

    private JsonNode invokeControl(E2bConnectRpcTransport.Endpoint endpoint, Map<String, Object> request,
                                   Instant deadline, boolean mutating) {
        E2bGuardBundle bundle = E2bGuardBundle.load();
        var events = process.run(endpoint.asRoot(), "python3", List.of("-I", "-S", "-c", bundle.bootstrap()),
                bundle.command("control", request), deadline);
        return E2bHelperResultDecoder.decode(events, 128 * 1024, mutating);
    }
}
