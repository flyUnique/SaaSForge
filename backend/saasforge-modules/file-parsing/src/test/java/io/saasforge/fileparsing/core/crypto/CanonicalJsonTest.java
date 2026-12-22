package io.saasforge.fileparsing.core.crypto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class CanonicalJsonTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void canonicalizesRecursivelyWithStableKeyOrderAndNumericFormatting() throws Exception {
        JsonNode left = objectMapper.readTree("""
                {
                  "b": 2,
                  "a": {
                    "z": true,
                    "m": [
                      3,
                      {"b": "β", "a": 1.0}
                    ]
                  }
                }
                """);
        JsonNode right = objectMapper.readTree("""
                {"a":{"m":[3,{"a":1,"b":"β"}],"z":true},"b":2}
                """);

        String canonical = CanonicalJson.toCanonicalString(left);

        assertThat(canonical).isEqualTo("{\"a\":{\"m\":[3,{\"a\":1,\"b\":\"β\"}],\"z\":true},\"b\":2}");
        assertThat(new String(CanonicalJson.toCanonicalBytes(left), StandardCharsets.UTF_8)).isEqualTo(canonical);
        assertThat(CanonicalJson.sha256Hex(left))
                .hasSize(64)
                .isEqualTo(CanonicalJson.sha256Hex(right));
    }
}
