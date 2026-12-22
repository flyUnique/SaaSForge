package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A bounded, literal replacement on explicit textual fields. The first match on each field wins. */
public final class FileParseRuleCleaningTransform implements FileParseProjectionTransform {
    private static final int MAXIMUM_FIELD_LENGTH = 16 * 1024;
    private final FileParseProjectionDescriptor descriptor;

    public FileParseRuleCleaningTransform(ObjectMapper mapper) {
        this.descriptor = new FileParseProjectionDescriptor(FileParseCleaningRules.CODE, FileParseCleaningRules.VERSION,
                FileParseImplementationDigests.of(FileParseRuleCleaningTransform.class, FileParseCleaningRules.class),
                FileParseStageCode.CLEAN, mapper.readTree("""
                        {"type":"object","additionalProperties":false,"properties":{"frozenCleaningRules":{"type":"object"}}}
                        """), FileParseProjectionDescriptor.Limits.DEFAULT);
    }

    @Override
    public FileParseProjectionDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public FileParseTransformEngine.Result execute(FileParseProjectionInput input) {
        var rules = FileParseCleaningRules.validate(input.parameters().path(FileParseCleaningRules.RUNTIME_PARAMETER));
        var candidate = input.candidates().getFirst();
        ObjectNode cleaned = (ObjectNode) candidate.value();
        var traces = new ArrayList<FileParseTransformEngine.Trace>();
        Set<JsonPointer> matchedFields = new HashSet<>();
        for (var rule : rules.rules()) {
            JsonNode original = cleaned.at(rule.field());
            if (!original.isString() || matchedFields.contains(rule.field())) continue;
            String replacement = replace(original.stringValue(), rule);
            if (replacement == null) continue;
            matchedFields.add(rule.field());
            if (replacement.equals(original.stringValue())) continue;
            StringNode updated = StringNode.valueOf(replacement);
            set(cleaned, rule.field(), updated);
            String pointer = rule.field().toString();
            traces.add(new FileParseTransformEngine.Trace(pointer, pointer, rule.id(), rules.version(),
                    FileParseTransformEngine.Operation.REPLACE, candidate.sourceRefs(), original, updated));
        }
        return new FileParseTransformEngine.Result(cleaned, traces, List.of());
    }

    private static void set(ObjectNode root, JsonPointer path, StringNode replacement) {
        JsonNode parent = root.at(path.head());
        JsonPointer token = path.last();
        if (parent instanceof ObjectNode object) {
            object.set(token.getMatchingProperty(), replacement);
        } else if (parent instanceof ArrayNode array) {
            array.set(token.getMatchingIndex(), replacement);
        } else {
            throw new IllegalArgumentException("cleaning rule must target an existing textual field");
        }
    }

    private static String replace(String source, FileParseCleaningRules.Rule rule) {
        if (source.length() > MAXIMUM_FIELD_LENGTH) {
            throw new IllegalArgumentException("cleaning text field exceeds the length budget");
        }
        return switch (rule.match()) {
            case EXACT -> source.equals(rule.text()) ? rule.replacement() : null;
            case PREFIX -> source.startsWith(rule.text())
                    ? bounded(rule.replacement() + source.substring(rule.text().length())) : null;
            case CONTAINS -> replaceOccurrences(source, rule.text(), rule.replacement());
        };
    }

    private static String replaceOccurrences(String source, String text, String replacement) {
        int match = source.indexOf(text);
        if (match < 0) return null;
        if (replacement.length() > text.length()) {
            int length = source.length();
            int growth = replacement.length() - text.length();
            for (int next = match; next >= 0; next = source.indexOf(text, next + text.length())) {
                length += growth;
                if (length > MAXIMUM_FIELD_LENGTH) {
                    throw new IllegalArgumentException("cleaned text field exceeds the length budget");
                }
            }
        }
        return source.replace(text, replacement);
    }

    private static String bounded(String value) {
        if (value.length() > MAXIMUM_FIELD_LENGTH) {
            throw new IllegalArgumentException("cleaned text field exceeds the length budget");
        }
        return value;
    }
}
