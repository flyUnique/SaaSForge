package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiOutputValidator;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared rendering for normal requests and frozen debug evaluations. */
final class FileParseAiPromptRenderer {
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    private final ObjectMapper json;
    private final AiOutputValidator validator;
    FileParseAiPromptRenderer(ObjectMapper json,AiOutputValidator validator) { this.json=json; this.validator=validator; }
    List<AiMessage> render(AiPromptTemplate template,Map<String,Object> variables) {
        validator.validate(json.valueToTree(variables),template.variableSchemaJson());
        return List.of(AiMessage.systemText(render(template.systemPromptTemplate(),variables)),AiMessage.userText(render(template.userPromptTemplate(),variables)));
    }
    private String render(String template,Map<String,Object> variables) {
        Matcher matcher=VARIABLE.matcher(template); StringBuffer rendered=new StringBuffer();
        while (matcher.find()) {
            Object value=variables.get(matcher.group(1));
            if (value==null) throw new IllegalArgumentException("AI prompt template variable is missing");
            var node=json.valueToTree(value);
            matcher.appendReplacement(rendered,Matcher.quoteReplacement(node.isTextual()?node.textValue():json.writeValueAsString(node)));
        }
        matcher.appendTail(rendered); return rendered.toString();
    }
}
