package io.saasforge.agent.core.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpResourceTemplatesTest {
    @TestFactory
    List<DynamicTest> matchesPinnedUpstreamStringScalarExpectations() throws Exception {
        JsonNode fixtures;
        try (var stream = getClass().getResourceAsStream("/mcp-rfc6570/string-scalar-cases.json")) {
            fixtures = new tools.jackson.databind.json.JsonMapper().readTree(stream);
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode fixture : fixtures) {
            Map<String, String> arguments = new HashMap<>();
            fixture.path("arguments").properties().forEach(entry -> arguments.put(entry.getKey(), entry.getValue().textValue()));
            String template = fixture.path("template").textValue();
            tests.add(DynamicTest.dynamicTest(fixture.path("source").asText() + " " + template, () -> {
                String actual = AgentMcpResourceTemplates.expand("context://test/" + template, arguments);
                List<String> expected = new ArrayList<>();
                JsonNode result = fixture.path("expected");
                if (result.isArray()) result.forEach(item -> expected.add("context://test/" + item.textValue()));
                else expected.add("context://test/" + result.textValue());
                assertThat(actual).isIn(expected);
            }));
        }
        return tests;
    }

    @Test
    void expandsEveryRfc6570OperatorUsingStringScalarArguments() {
        Map<String, String> values = Map.of("v", "a/b c");
        Map<String, String> cases = Map.of(
                "{v}", "a%2Fb%20c",
                "{+v}", "a/b%20c",
                "{#v}", "#a/b%20c",
                "{.v}", ".a%2Fb%20c",
                "{/v}", "/a%2Fb%20c",
                "{;v}", ";v=a%2Fb%20c",
                "{?v}", "?v=a%2Fb%20c",
                "{&v}", "&v=a%2Fb%20c");
        cases.forEach((expression, expected) -> assertThat(
                AgentMcpResourceTemplates.expand("context://guide/" + expression, values))
                .as(expression).isEqualTo("context://guide/" + expected));
    }

    @Test
    void preservesUnicodePrefixesExplodeAndEmptyScalarSemantics() {
        assertThat(AgentMcpResourceTemplates.expand("context://guide/{v:2}", Map.of("v", "中😀文")))
                .isEqualTo("context://guide/%E4%B8%AD%F0%9F%98%80");
        assertThat(AgentMcpResourceTemplates.expand("context://guide{?v*}", Map.of("v", "a,b")))
                .isEqualTo("context://guide?v=a%2Cb");
        assertThat(AgentMcpResourceTemplates.expand("context://guide{;v}{?v}", Map.of("v", "")))
                .isEqualTo("context://guide;v?v=");
        assertThat(AgentMcpResourceTemplates.expand("context://guide/{v}/{v}", Map.of("v", "100%")))
                .isEqualTo("context://guide/100%25/100%25");
        assertThat(AgentMcpResourceTemplates.expand("context://guide{?a.b,%61}", Map.of("a.b", "x", "%61", "y")))
                .isEqualTo("context://guide?a.b=x&%61=y");
        assertThat(AgentMcpResourceTemplates.expand("context://guide/{+v:1}", Map.of("v", "%F0%9F%98%80/end")))
                .isEqualTo("context://guide/%F0%9F%98%80");
        assertThat(AgentMcpResourceTemplates.expand("context://guide/{v:1}", Map.of("v", "%2Frest")))
                .isEqualTo("context://guide/%252F");
    }

    @Test
    void rejectsMissingOrExtraVariablesMalformedTemplatesAndInvalidExpandedUris() {
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("context://guide/{v}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("context://guide/{v}", Map.of("v", "x", "extra", "y")))
                .isInstanceOf(IllegalArgumentException.class);
        for (String template : new String[] {"context://guide/{", "context://guide/{v:0}",
                "context://guide/{v:10000}", "context://guide/{v:01}", "context://guide/{v:2*}", "context://guide/{bad-name}",
                "context://guide/{a..b}", "context://guide/{v,}", "context://guide/{}", "context://guide/{!v}",
                "context://guide/%ＧＧ", "context://guide/raw space", "context://guide/{v}}"}) {
            assertThatThrownBy(() -> AgentMcpResourceTemplates.validate(template))
                    .as(template).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("{v}", Map.of("v", "relative")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("context://guide/{v}", Map.of("v", "x".repeat(2048))))
                .isInstanceOf(IllegalArgumentException.class);
        var nullValue = new HashMap<String, String>();
        nullValue.put("v", null);
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("context://guide/{v}", nullValue))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentMcpResourceTemplates.expand("context://guide/{v}", Map.of("v", "\uD800")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
