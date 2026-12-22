package io.saasforge.contract.application;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.json.JsonValues;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

/** Single native content contract, independent from public string-ID serializers and file byte limits. */
public final class ContractTemplateDefinitionCodec {
    public static final int MAXIMUM_CONTENT_BYTES = 256 * 1024;
    private final ObjectMapper json = JsonContractSupport.strictMapper().rebuild().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    public String encode(ContractTemplateDefinition content) {
        String value = JsonContractSupport.canonicalJson(json.valueToTree(Objects.requireNonNull(content)));
        requireBudget(value);
        return value;
    }
    public ContractTemplateDefinition decode(String value) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > 4 * MAXIMUM_CONTENT_BYTES) throw invalid();
        final ContractTemplateDefinition content;
        try { content = json.readValue(value, ContractTemplateDefinition.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
        encode(content);
        return content;
    }
    public String digest(ContractTemplateDefinition content) { return Sha256Digests.bytes(encode(content).getBytes(StandardCharsets.UTF_8)); }
    public Map<String, Object> snapshot(ContractTemplateDefinition content) {
        encode(content);
        return JsonValues.immutableJsonMap(json.convertValue(content, new TypeReference<Map<String, Object>>() { }), "native contract publication");
    }
    private static void requireBudget(String value) {
        if (value.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_CONTENT_BYTES) throw new IllegalArgumentException("CONTRACT_METADATA_PAYLOAD_TOO_LARGE");
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_METADATA_CONTENT_INVALID"); }
}
