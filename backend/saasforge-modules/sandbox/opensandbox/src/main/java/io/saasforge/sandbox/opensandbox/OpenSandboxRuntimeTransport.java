package io.saasforge.sandbox.opensandbox;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.opensandbox.OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.sessionruntime.HttpSandboxFunctionRuntimeTransport;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class OpenSandboxRuntimeTransport implements SandboxFunctionRuntimeTransport {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final SandboxFunctionRuntimeTransport delegate;
    private final ObjectMapper objectMapper;
    private final String workspaceBinding;
    private final String physicalSessionBinding;

    public OpenSandboxRuntimeTransport(OpenSandboxSessionMaterial material) {
        this(
                new HttpSandboxFunctionRuntimeTransport(
                        Objects.requireNonNull(material, "material must not be null").runtimeAccess()),
                material.bindingDigest(),
                material.runtimeBearerToken());
    }

    OpenSandboxRuntimeTransport(
            SandboxFunctionRuntimeTransport delegate,
            String workspaceBinding,
            String physicalSessionSecret
    ) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.objectMapper = new tools.jackson.databind.json.JsonMapper();
        this.workspaceBinding = required(workspaceBinding, "workspaceBinding");
        this.physicalSessionBinding = SandboxContentDigests.sha256(
                required(physicalSessionSecret, "physicalSessionSecret")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Override
    public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
        Objects.requireNonNull(call, "call must not be null");
        Map<String, Object> document = read(call.body());
        Object rawPayload = document.get("payload");
        if (rawPayload != null && !(rawPayload instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("sandbox runtime payload must be an object");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        if (rawPayload instanceof Map<?, ?> values) {
            values.forEach((key, value) -> payload.put(String.valueOf(key), value));
        }
        bind(payload, "workspaceBinding", workspaceBinding);
        bind(payload, "physicalSessionBinding", physicalSessionBinding);
        document.put("payload", payload);
        return delegate.exchange(new SandboxFunctionRuntimeCall(
                call.operationType(),
                write(document),
                call.deadline(),
                call.canonicalRequestDigest(),
                call.traceParent().orElse(null)));
    }

    @Override
    public String endpointBindingDigest() {
        return delegate.endpointBindingDigest();
    }

    private Map<String, Object> read(byte[] bytes) {
        try {
            return new LinkedHashMap<>(objectMapper.readValue(bytes, MAP_TYPE));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("sandbox runtime call body is invalid", exception);
        }
    }

    private byte[] write(Map<String, Object> document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode sandbox runtime call", exception);
        }
    }

    private static void bind(Map<String, Object> payload, String name, String value) {
        Object existing = payload.putIfAbsent(name, value);
        if (existing != null && !value.equals(existing)) {
            throw new IllegalArgumentException("sandbox runtime " + name + " does not match the provider binding");
        }
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
