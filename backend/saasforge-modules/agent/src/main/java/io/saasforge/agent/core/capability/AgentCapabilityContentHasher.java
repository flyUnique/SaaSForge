package io.saasforge.agent.core.capability;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Full normalized governance hash for native local capabilities. Dedicated bindings own their own hash contract. */
public final class AgentCapabilityContentHasher {
    private AgentCapabilityContentHasher() { }
    public static String sha256Hex(AgentCapabilitySpecification specification) {
        var node = JsonContractSupport.strictMapper().valueToTree(Objects.requireNonNull(specification));
        return Sha256Digests.bytes(JsonContractSupport.canonicalJson(node).getBytes(StandardCharsets.UTF_8));
    }
}
