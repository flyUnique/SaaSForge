package io.saasforge.externalautomation.adapter.sandbox;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.externalautomation.autoconfigure.ExternalAutomationProperties;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.application.execution.SandboxProcessSpec;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class SandboxExternalAutomationInvocationAdapter implements ExternalAutomationInvocationPort {

    public static final String ACTOR_CODE = "EXTERNAL_AUTOMATION";
    private static final String REQUEST_SCHEMA_VERSION = "v1";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final SandboxExecutionFacade sandboxExecutionFacade;
    private final ObjectMapper objectMapper;
    private final ExternalAutomationProperties.SandboxProperties properties;
    private final ExternalAutomationSandboxResultCodec resultCodec;

    public SandboxExternalAutomationInvocationAdapter(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper,
            ExternalAutomationProperties.SandboxProperties properties
    ) {
        this.sandboxExecutionFacade = Objects.requireNonNull(
                sandboxExecutionFacade,
                "sandboxExecutionFacade must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
        this.resultCodec = new ExternalAutomationSandboxResultCodec(this.objectMapper);
    }

    @Override
    public ExternalAutomationInvocationOutcome invoke(AsyncJob job, ExternalAutomationExecutionRequest request) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(request, "request must not be null");
        if (job.sourceAppId() == null) {
            throw new IllegalStateException("external automation sandbox invocation requires sourceAppId");
        }
        if (job.attempts() < 1) {
            throw new IllegalStateException("external automation sandbox invocation requires a running async job attempt");
        }
        byte[] requestBytes = serializeRequest(job, request);
        String requestDigest = digest(requestBytes);
        SandboxExecutionResult result = sandboxExecutionFacade.executeAndWait(command(job, requestBytes, requestDigest));
        return mapResult(result);
    }

    private ExecuteSandboxProcessCommand command(
            AsyncJob job,
            byte[] requestBytes,
            String requestDigest
    ) {
        SandboxWorkspacePath requestPath = new SandboxWorkspacePath(properties.getRequestPath());
        SandboxWorkspacePath resultPath = new SandboxWorkspacePath(properties.getResultPath());
        return new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(
                        new SandboxRuntimeScope(job.tenantId(), job.sourceAppId()),
                        ACTOR_CODE,
                        null,
                        job.jobId().toString()
                ),
                ACTOR_CODE,
                job.jobId().toString(),
                properties.templateCodeFor(job.sourceAppId()),
                properties.templateVersionFor(job.sourceAppId()),
                properties.profileCodeFor(job.sourceAppId()),
                properties.profileVersionFor(job.sourceAppId()),
                properties.providerRouteCodeFor(job.sourceAppId()),
                properties.providerRouteVersionFor(job.sourceAppId()),
                processSpec(),
                List.of(new SandboxInlineInputArtifact(
                        requestPath,
                        requestBytes,
                        requestDigest,
                        safeFilename(requestPath.value()),
                        "application/json",
                        "EXTERNAL_AUTOMATION_REQUEST"
                )),
                Set.of(resultPath.value()),
                properties.getWaitTimeout(),
                idempotencyKey(job, requestDigest)
        );
    }

    private SandboxProcessSpec processSpec() {
        return new SandboxProcessSpec(
                properties.getExecutable(),
                properties.getArgs(),
                new SandboxWorkspacePath(properties.getCwd()),
                Map.of(),
                new SandboxProcessLimits(
                        properties.getCpuCount(),
                        properties.getMemoryBytes(),
                        properties.getOutputBytes(),
                        properties.getWallClockTimeout()
                )
        );
    }

    private byte[] serializeRequest(AsyncJob job, ExternalAutomationExecutionRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", REQUEST_SCHEMA_VERSION);
        payload.put("tenantId", job.tenantId().toString());
        payload.put("sourceAppId", job.sourceAppId().toString());
        payload.put("jobId", job.jobId().toString());
        payload.put("attempt", job.attempts());
        payload.put("traceId", job.traceId());
        payload.put("request", new TreeMap<>(objectMapper.convertValue(request, MAP_TYPE)));
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (JacksonException exception) {
            throw new IllegalStateException("sandbox external automation request serialization failed", exception);
        }
    }

    private ExternalAutomationInvocationOutcome mapResult(SandboxExecutionResult result) {
        if (result.status() == SandboxExecutionResult.Status.SUCCEEDED) {
            return new ExternalAutomationInvocationOutcome.Completed(resultCodec.decode(
                    inlineResultText(result),
                    properties.getMaxResultBytes()
            ));
        }
        if (result.status() == SandboxExecutionResult.Status.FAILED) {
            return new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                    "sandbox external automation process failed",
                    InvocationMode.SYNC
            );
        }
        String safeSummary = result.error() == null
                ? "sandbox external automation invocation outcome is unknown"
                : result.error().safeMessage();
        return new ExternalAutomationInvocationOutcome.AcceptanceUnknown(safeSummary, InvocationMode.SYNC);
    }

    private String inlineResultText(SandboxExecutionResult result) {
        Object outputs = result.safeOutput().get("outputs");
        if (!(outputs instanceof Map<?, ?> outputMap)) {
            throw invalidResult("missing output map");
        }
        Object output = outputMap.get(properties.getResultPath());
        if (!(output instanceof String text) || text.isBlank()) {
            throw invalidResult("missing result output");
        }
        return text;
    }

    private String idempotencyKey(AsyncJob job, String requestDigest) {
        Map<String, Object> source = new TreeMap<>();
        source.put("actor", ACTOR_CODE);
        source.put("tenantId", job.tenantId().toString());
        source.put("sourceAppId", job.sourceAppId().toString());
        source.put("jobId", job.jobId().toString());
        source.put("attempt", job.attempts());
        source.put("requestDigest", requestDigest);
        try {
            return digest(objectMapper.writeValueAsBytes(source));
        } catch (JacksonException exception) {
            throw new IllegalStateException("sandbox external automation idempotency key cannot be calculated", exception);
        }
    }

    private static String safeFilename(String path) {
        int index = path.lastIndexOf('/');
        return index >= 0 ? path.substring(index + 1) : path;
    }

    private static String digest(byte[] bytes) {
        return SandboxContentDigests.sha256(bytes);
    }

    private static IllegalStateException invalidResult(String reason) {
        return new IllegalStateException("sandbox external automation result is invalid: " + reason);
    }
}
