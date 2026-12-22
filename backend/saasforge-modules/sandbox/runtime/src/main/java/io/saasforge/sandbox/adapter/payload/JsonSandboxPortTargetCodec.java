package io.saasforge.sandbox.adapter.payload;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.port.SandboxPortTargetCodec;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;

import java.util.List;
import java.util.Objects;

/** Ordinary port lease target metadata; lease scope is validated without content encryption. */
public final class JsonSandboxPortTargetCodec implements SandboxPortTargetCodec {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @Override
    public StoredTarget encode(Context context, SandboxProviderPortTarget target) {
        Objects.requireNonNull(target, "target");
        try {
            return new StoredTarget(mapper.writeValueAsString(new Document(contextFields(context),
                    target.instance().value(), target.port(), target.protocol())));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("sandbox port target cannot be encoded");
        }
    }

    @Override
    public SandboxProviderPortTarget decode(Context context, StoredTarget stored) {
        Objects.requireNonNull(stored, "stored");
        try {
            Document document = mapper.readValue(stored.payload(), Document.class);
            if (!contextFields(context).equals(document.context())) {
                throw new IllegalArgumentException("sandbox port target does not match its trusted lease");
            }
            return new SandboxProviderPortTarget(new SandboxProviderInstanceReference(document.instanceId()),
                    document.port(), document.protocol());
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("sandbox port target cannot be decoded");
        }
    }

    private static List<String> contextFields(Context context) {
        Objects.requireNonNull(context, "context");
        return List.of(context.scope().tenantId().toString(), context.scope().sourceAppId().toString(),
                context.sandboxId().toString(), context.operationId().toString(), context.leaseId(), context.providerCode(),
                context.providerBindingDigest(), context.providerSessionDigest(), Long.toString(context.providerSessionVersion()),
                context.expiresAt().toString());
    }

    public record Document(List<String> context, String instanceId, int port, String protocol) { }
}
