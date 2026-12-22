package io.saasforge.sandbox.cloudfunction;

import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Defines the documented Cloud Function runtime dispatch operation for the owned bound entry point. */
final class CloudFunctionRuntimeDefinition implements FunctionDefinitionProvider {
    private static final Set<String> OPERATIONS = Arrays.stream(SandboxOperationType.values())
            .map(SandboxOperationType::name).collect(Collectors.toUnmodifiableSet());

    @Override
    public List<FunctionDefinition> definitions() {
        return List.of(new FunctionDefinition("sandbox.protocol.dispatch", Set.of(InvocationMode.SYNC),
                Set.of(ManagedFunctionTransport.DIRECT_HTTP), Duration.ofSeconds(30),
                SandboxFunctionRuntimeCall.MAX_REQUEST_BODY_BYTES, 1024 * 1024,
                CloudFunctionRuntimeDefinition::validInput, CloudFunctionRuntimeDefinition::validOutput, true));
    }

    private static boolean validInput(Map<String, Object> input) {
        if ("RECEIPT_READ".equals(input.get("operation"))) {
            return input.size() == 2 && input.get("original") instanceof Map<?, ?> original
                    && validOperation(original) && !"HEALTH".equals(original.get("operation"));
        }
        return validOperation(input);
    }

    private static boolean validOperation(Map<?, ?> input) {
        if (!SandboxFunctionRuntimeCodec.SCHEMA_VERSION.equals(input.get("schemaVersion"))
                || !text(input, "tenantId") || !text(input, "sourceAppId")
                || !text(input, "routeBindingDigest") || !text(input, "providerScopeTag")) return false;
        if ("HEALTH".equals(input.get("operation"))) return true;
        return input.get("operation") instanceof String operation && OPERATIONS.contains(operation)
                && text(input, "operationId") && text(input, "requestId") && text(input, "sandboxId")
                && text(input, "idempotencyKey") && text(input, "canonicalRequestDigest")
                && text(input, "leaseId") && text(input, "fencingToken") && input.get("payload") instanceof Map<?, ?>;
    }

    private static boolean validOutput(Map<String, Object> output) {
        if (output.get("ok") instanceof Boolean) {
            return SandboxFunctionRuntimeCodec.SCHEMA_VERSION.equals(output.get("protocolVersion"));
        }
        return SandboxFunctionRuntimeCodec.SCHEMA_VERSION.equals(output.get("schemaVersion"))
                && text(output, "operationId") && text(output, "requestId") && text(output, "status");
    }

    private static boolean text(Map<?, ?> values, String name) {
        return values.get(name) instanceof String text && !text.isBlank();
    }
}
