package io.saasforge.sandbox.opensandbox;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeAccess;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeHeader;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

public final class OpenSandboxSessionMaterialCodec {

    public static final String FORMAT = "opensandbox-session-v1";

    private final ObjectMapper objectMapper;

    public OpenSandboxSessionMaterialCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild()
                .findAndAddModules()
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    }

    public SandboxProviderSessionMaterial encode(OpenSandboxSessionMaterial material) {
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(material);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode OpenSandbox session material", exception);
        }
        return new SandboxProviderSessionMaterial(FORMAT, bytes, SandboxContentDigests.sha256(bytes), java.util.Set.of("runtimeBearerToken", "signedHeaders"));
    }

    public OpenSandboxSessionMaterial decode(SandboxProviderSessionMaterial encoded) {
        Objects.requireNonNull(encoded, "encoded must not be null");
        if (!FORMAT.equals(encoded.format())) {
            throw new SandboxProtocolException("OpenSandbox session material format is invalid");
        }
        return encoded.use(bytes -> {
            if (!SandboxContentDigests.sha256(bytes).equals(encoded.digest())) {
                throw new SandboxProtocolException("OpenSandbox session material digest is invalid");
            }
            try {
                return objectMapper.readValue(bytes, OpenSandboxSessionMaterial.class);
            } catch (JacksonException exception) {
                throw new SandboxProtocolException("OpenSandbox session material payload is invalid");
            }
        });
    }

    public record OpenSandboxSessionMaterial(
            String openSandboxId,
            URI runtimeEndpoint,
            Map<String, String> signedHeaders,
            String runtimeBearerToken,
            String providerState,
            long generation,
            Instant hardExpiresAt,
            Instant accessExpiresAt,
            String runtimeInstanceId,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {

        public OpenSandboxSessionMaterial {
            openSandboxId = text(openSandboxId, "openSandboxId");
            Objects.requireNonNull(runtimeEndpoint, "runtimeEndpoint must not be null");
            signedHeaders = Map.copyOf(Objects.requireNonNull(signedHeaders, "signedHeaders must not be null"));
            runtimeBearerToken = text(runtimeBearerToken, "runtimeBearerToken");
            providerState = text(providerState, "providerState");
            if (generation <= 0) {
                throw new IllegalArgumentException("generation must be positive");
            }
            Objects.requireNonNull(hardExpiresAt, "hardExpiresAt must not be null");
            Objects.requireNonNull(accessExpiresAt, "accessExpiresAt must not be null");
            runtimeInstanceId = text(runtimeInstanceId, "runtimeInstanceId");
            if (bindingDigest == null || !bindingDigest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("bindingDigest must be a sha256 digest");
            }
            positive(tenantId, "tenantId");
            positive(sourceAppId, "sourceAppId");
            positive(logicalSandboxId, "logicalSandboxId");
        }

        public SandboxFunctionRuntimeAccess runtimeAccess() {
            ArrayList<SandboxFunctionRuntimeHeader> headers = new ArrayList<>();
            signedHeaders.forEach((name, value) -> {
                if ("authorization".equalsIgnoreCase(name)) {
                    throw new SandboxProtocolException(
                            "OpenSandbox signed endpoint must not replace runtime Authorization");
                }
                headers.add(SandboxFunctionRuntimeHeader.signedAccess(name, value));
            });
            headers.add(SandboxFunctionRuntimeHeader.authorization("Bearer " + runtimeBearerToken));
            if ("http".equalsIgnoreCase(runtimeEndpoint.getScheme())) {
                return SandboxFunctionRuntimeAccess.loopbackHttp(runtimeEndpoint, headers);
            }
            return SandboxFunctionRuntimeAccess.https(runtimeEndpoint, headers);
        }

        public void requireBinding(OpenSandboxBinding binding, SandboxRuntimeScope scope, Long sandboxId) {
            Objects.requireNonNull(binding, "binding must not be null");
            if (!binding.bindingDigest().equals(bindingDigest)
                    || !scope.tenantId().equals(tenantId)
                    || !scope.sourceAppId().equals(sourceAppId)
                    || !sandboxId.equals(logicalSandboxId)) {
                throw new SandboxLeaseLostException("OpenSandbox session material does not match the trusted binding");
            }
        }

        @Override
        public String toString() {
            return "OpenSandboxSessionMaterial[openSandboxId=" + openSandboxId
                    + ", runtimeEndpoint=[REDACTED], signedHeaders=[REDACTED], runtimeBearerToken=[REDACTED]"
                    + ", providerState=" + providerState + ", generation=" + generation
                    + ", hardExpiresAt=" + hardExpiresAt + ", accessExpiresAt=" + accessExpiresAt
                    + ", runtimeInstanceId=" + runtimeInstanceId + ", bindingDigest=" + bindingDigest
                    + ", tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                    + ", logicalSandboxId=" + logicalSandboxId + "]";
        }

        private static String text(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
            return value;
        }

        private static void positive(Long value, String name) {
            if (value == null || value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }
    }
}
