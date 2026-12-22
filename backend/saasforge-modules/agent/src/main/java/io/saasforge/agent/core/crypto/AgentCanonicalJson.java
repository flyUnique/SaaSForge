package io.saasforge.agent.core.crypto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.DeserializationFeature;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import java.nio.charset.StandardCharsets;

/** Native Agent hashing uses the shared exact and bounded JSON contract. */
public final class AgentCanonicalJson {
    public AgentCanonicalJson() { }
    public static byte[] canonicalBytes(JsonNode node) { return canonicalString(node).getBytes(StandardCharsets.UTF_8); }
    public static String canonicalString(JsonNode node) { return JsonContractSupport.canonicalJson(node); }
    public static String sha256Hex(JsonNode node) { return Sha256Digests.bytes(canonicalBytes(node)); }
    public static ObjectMapper nativeMapper() {
        return JsonContractSupport.strictMapper()
                .rebuild().enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
    }
    public static String canonicalValue(Object value) {
        return canonicalString(nativeMapper().valueToTree(value));
    }
    public static String sha256Value(Object value) {
        return Sha256Digests.bytes(canonicalValue(value).getBytes(StandardCharsets.UTF_8));
    }

}
