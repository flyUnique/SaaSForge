package io.saasforge.ai.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.port.AiToolChoiceMode;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiFinalTextStreamTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    @Test void emitsOnlyDeclaredFinalTextBeforeClosingQuote() {
        var text = new ArrayList<String>();
        var filter = new AiFinalTextStream(json.createObjectNode().put("type", "string"), AiToolChoiceMode.AUTO, text::add);
        filter.accept("{\"outcome\":\"FINAL\",\"assistant\":\"hello");
        assertThat(String.join("", text)).isEqualTo("hello");
        filter.accept("世界\"}");
        assertThat(String.join("", text)).isEqualTo("hello世界");
    }
    @Test void buffersAssistantBeforeDiscriminatorAndHandlesEveryEscapeBoundary() {
        var text = new ArrayList<String>();
        var filter = new AiFinalTextStream(json.createObjectNode().put("type", "string"), AiToolChoiceMode.AUTO, text::add);
        String prefix = "{\"assistant\":\"你\\uD83D\\uDE00\\n\\\\\\\"\",";
        prefix.chars().forEach(c -> filter.accept(String.valueOf((char)c)));
        assertThat(text).isEmpty();
        "\"outcome\":\"FINAL\"}".chars().forEach(c -> filter.accept(String.valueOf((char)c)));
        assertThat(String.join("", text)).isEqualTo("你😀\n\\\"");
        assertThat(text).noneMatch(s -> s.length() == 1 && Character.isSurrogate(s.charAt(0)));
    }
    @Test void doesNotExposePlannerToolsRequiredFinalOrArbitraryStructuredStrings() {
        for (String body : new String[]{"{\"outcome\":\"TOOL_INTENT\",\"tool\":{\"arguments\":{\"password\":\"secret\"}}}",
                "{\"tool\":{\"arguments\":{\"password\":\"secret\"}},\"outcome\":\"TOOL_INTENT\"}"}) {
            var text = new ArrayList<String>();
            var filter = new AiFinalTextStream(json.createObjectNode().put("type", "string"), AiToolChoiceMode.AUTO, text::add);
            body.chars().forEach(c -> filter.accept(String.valueOf((char)c)));
            assertThat(text).isEmpty();
        }
        for (var mode : AiToolChoiceMode.values()) {
            var text = new ArrayList<String>();
            new AiFinalTextStream(json.createObjectNode().put("type", "object"), mode, text::add)
                    .accept("{\"outcome\":\"FINAL\",\"assistant\":{\"private\":\"secret\"}}");
            assertThat(text).isEmpty();
        }
        var text = new ArrayList<String>();
        new AiFinalTextStream(json.createObjectNode().put("type", "string"), AiToolChoiceMode.REQUIRED, text::add)
                .accept("{\"outcome\":\"FINAL\",\"assistant\":\"secret\"}");
        assertThat(text).isEmpty();
    }
    @Test void rejectsDuplicateDiscriminatorsAndLateConflictingFields() {
        for (String suffix : new String[]{",\"outcome\":\"TOOL_INTENT\"}", ",\"assistant\":\"other\"}", ",\"tool\":{}}", ",\"unknown\":1}"}) {
            var text = new ArrayList<String>();
            var filter = new AiFinalTextStream(json.createObjectNode().put("type", "string"), AiToolChoiceMode.AUTO, text::add);
            filter.accept("{\"outcome\":\"FINAL\",\"assistant\":\"hello\"");
            assertThatThrownBy(() -> filter.accept(suffix)).isInstanceOf(IllegalArgumentException.class);
            assertThat(String.join("", text)).isEqualTo("hello");
        }
    }
}
