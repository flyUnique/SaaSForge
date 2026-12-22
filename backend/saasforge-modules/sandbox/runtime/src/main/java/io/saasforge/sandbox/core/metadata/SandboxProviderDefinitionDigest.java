package io.saasforge.sandbox.core.metadata;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Stable registered declarations; this digest is not an external health result. */
public final class SandboxProviderDefinitionDigest {
    private SandboxProviderDefinitionDigest() { }
    public static String digest(SandboxProviderBinding binding) {
        Objects.requireNonNull(binding);var provider = binding.provider();
        var value = Map.of("provider", binding.providerCode(), "protocol", binding.protocolVersion(),
                "preparation", provider.conformanceDeclaration().bindingPreparation(),
                "operations", provider.conformanceDeclaration().supportedOperations().stream().map(Enum::name).sorted().toList(),
                "scopes", provider.allowedRouteScopes().stream().map(Enum::name).sorted().toList(),
                "fields", provider.routeFields().stream().map(field -> Map.of("name",field.name(),"required",field.required(),"options",field.options())).toList());
        return Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(value)).getBytes(StandardCharsets.UTF_8));
    }
}
