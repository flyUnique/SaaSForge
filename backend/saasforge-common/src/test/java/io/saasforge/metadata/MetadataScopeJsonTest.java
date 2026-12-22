package io.saasforge.metadata;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataScopeJsonTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @ParameterizedTest
    @EnumSource(MetadataScope.class)
    void readsAndWritesOnlyTheCurrentExactName(MetadataScope scope) throws Exception {
        String json = "\"" + scope.name() + "\"";
        assertThat(mapper.readValue(json, MetadataScope.class)).isEqualTo(scope);
        assertThat(mapper.writeValueAsString(scope)).isEqualTo(json);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "2", "\"0\"", "\"1\"", "\"2\"", "\"APP \"",
            "\" APP\"", "\"app\"", "true", "{}", "[]", "\"PLATFORM\""})
    void rejectsOrdinalAliasesCoercionAndUnknownNames(String json) {
        assertThatThrownBy(() -> mapper.readValue(json, MetadataScope.class))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
    }
}
