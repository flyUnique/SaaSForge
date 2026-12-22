package io.saasforge.sandbox.cloudfunction;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonValues;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ManagedFunctionSandboxRuntimeTransport implements SandboxFunctionRuntimeTransport {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final ManagedFunctionBoundInvocationService invocationService;
    private final ObjectMapper objectMapper;
    private final SandboxProviderCredentialPort credentialPort;
    private final SandboxRuntimeScope scope;
    private final CloudFunctionCredentials managedCredentials;
    private final SandboxProviderRequestContext context;
    private final CloudFunctionProviderBinding binding;
    private final String providerSessionId;
    private final String physicalSessionBinding;
    private final String endpointBindingDigest;

    public ManagedFunctionSandboxRuntimeTransport(
            ManagedFunctionBoundInvocationService invocationService,
            ObjectMapper objectMapper,
            SandboxProviderCredentialPort credentialPort,
            SandboxRuntimeScope scope,
            CloudFunctionProviderBinding binding,
            String providerSessionId,
            String physicalSessionBinding
    ) {
        this(invocationService, objectMapper, credentialPort, scope, binding, providerSessionId, physicalSessionBinding, null, null);
    }

    ManagedFunctionSandboxRuntimeTransport(ManagedFunctionBoundInvocationService invocationService, ObjectMapper objectMapper,
            SandboxProviderCredentialPort credentialPort, SandboxRuntimeScope scope, CloudFunctionProviderBinding binding,
            String providerSessionId, String physicalSessionBinding, CloudFunctionCredentials managedCredentials,
            SandboxProviderRequestContext context) {
        this.managedCredentials = managedCredentials;
        this.context = context;
        this.invocationService = Objects.requireNonNull(invocationService, "invocationService must not be null");
        this.objectMapper = io.saasforge.common.json.JsonContractSupport.strictCopy(objectMapper);
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.binding = Objects.requireNonNull(binding, "binding must not be null");
        this.providerSessionId = required(providerSessionId, "providerSessionId");
        this.physicalSessionBinding = digest(physicalSessionBinding, "physicalSessionBinding");
        this.endpointBindingDigest = SandboxContentDigests.sha256((
                binding.managedFunction().bindingDigest() + '\n'
                        + binding.managedFunction().target().sessionRouting().type() + '\n'
                        + binding.managedFunction().target().sessionRouting().keyName() + '\n'
                        + providerSessionId).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
        return exchange(call, false);
    }

    SandboxFunctionRuntimeExchange readReceipt(SandboxFunctionRuntimeCall call) {
        return exchange(call, true);
    }

    private SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call, boolean receiptOnly) {
        Objects.requireNonNull(call, "call must not be null");
        Map<String, Object> input = bindRuntimeAffinity(read(call.body()), binding, physicalSessionBinding);
        ManagedFunctionRouteBinding managedFunction = binding.managedFunction();
        if (receiptOnly && !canObservePending()) return unconfirmedReceipt(input);
        ManagedFunctionTransportHeaders headers = call.traceParent()
                .map(ManagedFunctionTransportHeaders::ofTraceparent)
                .orElseGet(ManagedFunctionTransportHeaders::empty)
                .withSessionAffinity(managedFunction.target(), providerSessionId);
        if (managedCredentials != null) {
            var wireCall = wireCall(call, input);
            return managedCredentials.useRuntime(context, binding, providerSessionId, physicalSessionBinding, wireCall, (grant, intent) -> {
                boolean receiptRead = intent == CloudFunctionCredentials.RuntimeIntent.READ_RECEIPT;
                if (receiptOnly && !receiptRead) return unconfirmedReceipt(input);
                Map<String, Object> wire = receiptRead ? Map.of("operation", "RECEIPT_READ", "original", input) : input;
                var result = invocationService.invoke(managedFunction, command(wire, input, call),
                        headers.withBearerGrant(managedFunction.target().endpoint(), grant));
                if (receiptRead && (result.output() == null || !"SUCCEEDED".equals(result.output().get("status"))
                        || receiptOnly && !hasOriginalReceipt(result.output()))) {
                    return unconfirmedReceipt(input);
                }
                return exchange(result);
            });
        }
        return credentialPort.use(scope, "cloud-function",
                new SandboxProviderCredentialReference(binding.runtimeCredentialReference()), "cloud-function-runtime-invocation",
                secret -> exchange(invocationService.invoke(managedFunction, command(input, input, call),
                        headers.withBearerToken(managedFunction.target().endpoint(), credential(secret)))));
    }

    private static boolean hasOriginalReceipt(Map<String, Object> output) {
        return output.get("receipt") instanceof Map<?, ?> receipt
                && receipt.get("providerRequestId") instanceof String requestId && !requestId.isBlank()
                && receipt.get("acceptedAt") instanceof String acceptedAt && !acceptedAt.isBlank();
    }

    private SandboxFunctionRuntimeExchange unconfirmedReceipt(Map<String, Object> input) {
        return new SandboxFunctionRuntimeExchange(200, write(Map.of(
                "schemaVersion", "sandbox-function-v1", "operationId", input.get("operationId"),
                "requestId", input.get("requestId"), "status", "UNKNOWN", "error", Map.of(
                        "code", "SANDBOX_RECEIPT_UNCONFIRMED", "category", "ACCEPTANCE_UNKNOWN",
                        "safeMessage", "the original operation receipt is unavailable", "retryableBeforeAccept", false))),
                binding.managedFunction().target().endpoint());
    }

    private SandboxFunctionRuntimeCall wireCall(SandboxFunctionRuntimeCall call, Map<String, Object> input) {
        return new SandboxFunctionRuntimeCall(call.operationType(), write(input), call.deadline(), call.canonicalRequestDigest(),
                call.traceParent().orElse(null));
    }

    private ManagedFunctionInvokeCommand command(Map<String, Object> wire, Map<String, Object> original, SandboxFunctionRuntimeCall call) {
        return new ManagedFunctionInvokeCommand(binding.managedFunction().functionCode(), InvocationMode.SYNC, wire,
                "sandbox-runtime-" + (context == null ? stable(original.get("operationId"), call.operationType().toLowerCase())
                        : context.operationIdentity().operationId().toString()),
                context == null || context.jobProof() == null ? stable(original.get("leaseId"), "sandbox-runtime-health")
                        : context.jobProof().jobId().toString(),
                scope.tenantId().toString(), scope.sourceAppId().toString(), null);
    }

    @Override
    public boolean canObservePending() {
        return managedCredentials != null && context != null && context.jobProof() != null && context.jobProof().reconciliation();
    }

    private SandboxFunctionRuntimeExchange exchange(ManagedFunctionInvokeResult result) {
        var managedFunction = binding.managedFunction();
        if (result.executionStatus() != ExecutionStatus.COMPLETED || result.output() == null) {
            return new SandboxFunctionRuntimeExchange(502, new byte[]{'{', '}'}, managedFunction.target().endpoint());
        }
        return new SandboxFunctionRuntimeExchange(
                200,
                write(result.output()),
                managedFunction.target().endpoint());
    }

    @Override
    public String endpointBindingDigest() {
        return endpointBindingDigest;
    }

    private Map<String, Object> read(byte[] bytes) {
        try {
            return objectMapper.readValue(bytes, MAP_TYPE);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("sandbox runtime call body is invalid", exception);
        }
    }

    private byte[] write(Map<String, Object> output) {
        try {
            return objectMapper.writeValueAsBytes(output);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode sandbox runtime result", exception);
        }
    }

    public static Map<String, Object> bindRuntimeAffinity(Map<String, Object> rawInput, CloudFunctionProviderBinding binding,
            String physicalSessionBinding) {
        Map<String, Object> input = new LinkedHashMap<>(rawInput);
        Object rawPayload = input.get("payload");
        if (rawPayload != null && !(rawPayload instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("sandbox runtime payload must be an object");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        if (rawPayload instanceof Map<?, ?> values) {
            values.forEach((key, value) -> payload.put(String.valueOf(key), value));
        }
        bind(payload, "workspaceBinding", binding.workspaceBinding());
        bind(payload, "physicalSessionBinding", physicalSessionBinding);
        input.put("payload", payload);
        return JsonValues.immutableJsonMap(input, "sandbox runtime wire input");
    }

    private static void bind(Map<String, Object> payload, String name, String value) {
        Object existing = payload.putIfAbsent(name, value);
        if (existing != null && !value.equals(existing)) {
            throw new IllegalArgumentException("sandbox runtime " + name + " does not match the provider binding");
        }
    }

    private static String credential(byte[] secret) {
        if (secret == null || secret.length < 16) {
            throw new IllegalArgumentException("cloud-function runtime credential must contain at least 16 bytes");
        }
        String value = new String(secret, StandardCharsets.UTF_8);
        if (value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("cloud-function runtime credential is invalid");
        }
        return value;
    }

    private static String stable(Object value, String fallback) {
        return value instanceof String text && !text.isBlank() ? text : fallback;
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    @Override
    public String toString() {
        return "ManagedFunctionSandboxRuntimeTransport[target=" + binding.managedFunction().target().code()
                + ", providerSessionId=[REDACTED], endpointBindingDigest=" + endpointBindingDigest + ']';
    }
}
