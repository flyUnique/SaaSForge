package io.saasforge.agent.core.capability;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentCapabilityDefinitionsTest {
    @ParameterizedTest
    @ValueSource(strings = {"$ref", "$dynamicRef", "$recursiveRef"})
    void rejectsExternalReferencesWithoutNetworkLookup(String keyword) {
        var schema = new tools.jackson.databind.json.JsonMapper().createObjectNode().put(keyword, "https://unreachable.example/schema");
        assertThatThrownBy(() -> AgentCapabilityDefinitions.schema(schema))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("External capability schema reference");
    }
}
