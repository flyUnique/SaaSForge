package io.saasforge.sandbox.e2b;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;

import java.time.Instant;
import java.util.Objects;

public final class E2bSessionMaterialCodec {

    public static final String FORMAT = "e2b-session-v2";

    private final ObjectMapper objectMapper;

    public E2bSessionMaterialCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build()
                .rebuild().findAndAddModules()
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    }

    public SandboxProviderSessionUpdate.Replace replace(
            String sandboxId,
            String domain,
            String envdAccessToken,
            String trafficToken,
            Instant physicalExpiresAt,
            long generation,
            String bindingDigest,
            SandboxRuntimeScope scope,
            Long logicalSandboxId
    ) {
        SessionDocument document = new SessionDocument(
                sandboxId, domain, envdAccessToken, trafficToken, physicalExpiresAt, generation,
                bindingDigest, scope.tenantId(), scope.sourceAppId(), logicalSandboxId);
        byte[] bytes = write(document);
        return new SandboxProviderSessionUpdate.Replace(
                new SandboxProviderSessionMaterial(FORMAT, bytes, SandboxContentDigests.sha256(bytes), java.util.Set.of("envdAccessToken", "trafficToken")));
    }

    public E2bSessionCredentials decode(SandboxProviderSessionMaterial material) {
        Objects.requireNonNull(material, "material must not be null");
        if (!FORMAT.equals(material.format())) {
            throw new SandboxProtocolException("E2B session material format is unsupported");
        }
        return material.use(bytes -> {
            if (!material.digest().equals(SandboxContentDigests.sha256(bytes))) {
                throw new SandboxProtocolException("E2B session material digest does not match its payload");
            }
            SessionDocument document = read(bytes);
            return new E2bSessionCredentials(
                    document.sandboxId(), document.domain(), document.envdAccessToken(), document.trafficToken(),
                    document.physicalExpiresAt(), document.generation(), document.bindingDigest(),
                    document.tenantId(), document.sourceAppId(), document.logicalSandboxId());
        });
    }

    private byte[] write(SessionDocument document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to encode E2B session material", exception);
        }
    }

    private SessionDocument read(byte[] bytes) {
        try {
            return objectMapper.readValue(bytes, SessionDocument.class);
        } catch (JacksonException exception) {
            throw new SandboxProtocolException("E2B session material payload is invalid");
        }
    }

    private record SessionDocument(
            String sandboxId,
            String domain,
            String envdAccessToken,
            String trafficToken,
            Instant physicalExpiresAt,
            long generation,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {
    }
}
