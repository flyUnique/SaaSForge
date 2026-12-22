package io.saasforge.agent.core.crypto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class AgentCanonicalJsonTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    record CompleteSnapshot(String name, String description) { }

    @Test
    void nativeSnapshotsRequireEveryCurrentFieldEvenWhenNullable() throws Exception {
        var mapper = AgentCanonicalJson.nativeMapper();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mapper.readValue("{\"name\":\"current\"}", CompleteSnapshot.class))
                .isInstanceOf(tools.jackson.databind.DatabindException.class);
        assertThat(mapper.readValue("{\"name\":\"current\",\"description\":null}", CompleteSnapshot.class).description()).isNull();
    }

    @Test
    void rejectsUnboundedDecimalExpansionUsingSharedJsonBudget() {
        var value = tools.jackson.databind.node.DecimalNode.valueOf(new java.math.BigDecimal("1e-2000000"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> AgentCanonicalJson.canonicalString(value)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void objectKeysAndNumbersAreCanonicalizedForStableHashing() throws Exception {
        JsonNode first = OBJECT_MAPPER.readTree("{\"b\":2.0,\"a\":1.00}");
        JsonNode second = OBJECT_MAPPER.readTree("{\"a\":1,\"b\":2}");

        assertThat(AgentCanonicalJson.canonicalString(first))
                .isEqualTo("{\"a\":1,\"b\":2}");
        assertThat(AgentCanonicalJson.canonicalBytes(first))
                .isEqualTo("{\"a\":1,\"b\":2}".getBytes(StandardCharsets.UTF_8));
        assertThat(AgentCanonicalJson.sha256Hex(first))
                .isEqualTo("43258cff783fe7036d8a43033f830adfc60ec037382473548ac742b888292777");
        assertThat(AgentCanonicalJson.sha256Hex(second))
                .isEqualTo(AgentCanonicalJson.sha256Hex(first));
    }

    @Test
    void arraysKeepOrderAndStringsUseJsonEscaping() throws Exception {
        JsonNode node = OBJECT_MAPPER.readTree("{\"z\":[\"b\",\"a\"],\"quote\":\"a\\nb\"}");

        assertThat(AgentCanonicalJson.canonicalString(node))
                .isEqualTo("{\"quote\":\"a\\nb\",\"z\":[\"b\",\"a\"]}");
    }
}
