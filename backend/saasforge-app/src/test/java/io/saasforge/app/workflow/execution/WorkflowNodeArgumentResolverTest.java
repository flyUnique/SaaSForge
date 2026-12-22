package io.saasforge.app.workflow.execution;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNodeArgumentResolverTest {
    @Test
    void onlyResolvesCurrentArgumentReferenceField() {
        var result = WorkflowNodeArgumentResolver.resolve(Map.of(
                "arguments", Map.of("literal", "fixed"), "argument_refs", Map.of("mapped", "name")),
                Map.of("name", "Input"), new tools.jackson.databind.json.JsonMapper());
        assertThat(result.get("literal").textValue()).isEqualTo("fixed");
        assertThat(result.has("mapped")).isFalse();
    }

    @Test
    void preservesExplicitNullForExactInputKeys() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", null);
        var result = WorkflowNodeArgumentResolver.resolve(Map.of("argumentRefs", Map.of("companyName", "name")), input, new tools.jackson.databind.json.JsonMapper());
        assertThat(result.has("companyName")).isTrue();
        assertThat(result.get("companyName").isNull()).isTrue();
        assertThat(input).containsKey("name");
    }

    @Test
    void doesNotReinterpretDotsAsNestedPaths() {
        assertThatThrownBy(() -> WorkflowNodeArgumentResolver.resolve(Map.of("argumentRefs", Map.of("companyName", "company.name")),
                Map.of("company", Map.of("name", "Example")), new tools.jackson.databind.json.JsonMapper())).isInstanceOf(IllegalArgumentException.class);
    }
}
