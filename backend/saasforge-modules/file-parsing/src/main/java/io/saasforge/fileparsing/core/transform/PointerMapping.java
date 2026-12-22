package io.saasforge.fileparsing.core.transform;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;

final class PointerMapping {
    private final String version;
    private final List<String> refs;
    private final List<FileParseTransformEngine.Trace> traces;
    private final List<FileParseTransformEngine.Problem> problems;

    PointerMapping(String version, List<String> refs, List<FileParseTransformEngine.Trace> traces,
                   List<FileParseTransformEngine.Problem> problems) {
        this.version = version;
        this.refs = refs;
        this.traces = traces;
        this.problems = problems;
    }

    ObjectNode map(JsonNode source, List<TransformRules.Field> fields, String sourceBase, String targetBase) {
        ObjectNode target = JsonNodeFactory.instance.objectNode();
        for (TransformRules.Field field : fields) {
            JsonNode before = source.at(field.source());
            JsonNode value = before;
            boolean useDefault = before.isMissingNode() && field.definition().has("default");
            if (useDefault) value = field.definition().path("default");
            if (value.isMissingNode()) {
                if (TransformRules.flag(field.definition(), "required", false)) {
                    problem("MAPPING_REQUIRED", targetBase + field.target(), "Required source is missing");
                }
                continue;
            }
            if (field.definition().has("factor")) {
                try {
                    withinNumberBudget(new BigDecimal(TransformRules.textOrNumber(field.definition().path("factor"))));
                } catch (IllegalArgumentException | ArithmeticException invalidFactor) {
                    problem("MAPPING_INVALID_VALUE", targetBase + field.target(), "Source does not satisfy the declared conversion");
                    continue;
                }
            }
            try {
                if (TransformRules.flag(field.definition(), "repairOnInvalid", false)
                        && value.toString().length() > 4096) {
                    throw new IllegalArgumentException("repairable scalar exceeds input budget");
                }
                JsonNode after = convert(value, field, sourceBase, targetBase);
                TransformRules.set(target, field.target(), after);
                traces.add(new FileParseTransformEngine.Trace(sourceBase + field.source(), targetBase + field.target(),
                        field.id(), version, useDefault ? FileParseTransformEngine.Operation.DEFAULT : FileParseTransformEngine.Operation.MAP,
                        refs, before.isMissingNode() ? JsonNodeFactory.instance.nullNode() : before, after));
            } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException exception) {
                if (!(exception instanceof MappingResourceLimitException) && !useDefault
                        && TransformRules.flag(field.definition(), "repairOnInvalid", false)
                        && !value.isObject() && !value.isArray() && value.toString().length() <= 4096) {
                    problems.add(new FileParseTransformEngine.Problem("MAPPING_REPAIR_REQUIRED", targetBase + field.target(),
                            "Source requires quality repair before its declared conversion", false,
                            new FileParseTransformEngine.DeferredConversion(sourceBase + field.source(), value, field.id())));
                } else {
                    problem("MAPPING_INVALID_VALUE", targetBase + field.target(), "Source does not satisfy the declared conversion");
                }
            }
        }
        return target;
    }

    private JsonNode convert(JsonNode value, TransformRules.Field field, String sourceBase, String targetBase) {
        JsonNode rule = field.definition();
        return switch (field.type()) {
            case COPY -> value.deepCopy();
            case STRING -> {
                TransformRules.require(value.isTextual(), "string requires text");
                yield value.deepCopy();
            }
            case DECIMAL, INTEGER -> {
                String text = TransformRules.textOrNumber(value);
                TransformRules.require(text.matches("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"), "invalid decimal");
                BigDecimal decimal;
                try {
                    decimal = withinNumberBudget(new BigDecimal(text));
                } catch (NumberFormatException exponentOverflow) {
                    throw new MappingResourceLimitException();
                }
                if (rule.has("factor")) {
                    BigDecimal factor = withinNumberBudget(new BigDecimal(TransformRules.textOrNumber(rule.path("factor"))));
                    decimal = withinNumberBudget(decimal.multiply(factor));
                }
                yield field.type() == TransformRules.ValueType.INTEGER
                        ? JsonNodeFactory.instance.numberNode(decimal.toBigIntegerExact())
                        : JsonNodeFactory.instance.numberNode(decimal);
            }
            case DATE -> {
                TransformRules.require(value.isTextual(), "date requires text");
                DateTimeFormatter formatter = DateTimeFormatter.ofPattern(rule.path("pattern").asText(), Locale.ROOT)
                        .withResolverStyle(ResolverStyle.STRICT);
                yield JsonNodeFactory.instance.stringNode(LocalDate.parse(value.asText(), formatter).toString());
            }
            case ENUM -> {
                TransformRules.require(value.isTextual(), "enum requires text");
                JsonNode normalized = FileParseSchemaValueNormalizer.normalize(value, TransformRules.enumSchema(rule));
                boolean found = false;
                for (JsonNode option : rule.path("enum")) if (option.equals(normalized)) found = true;
                TransformRules.require(found, "undeclared enum value");
                yield normalized;
            }
            case ARRAY -> {
                TransformRules.require(value.isArray(), "array requires an array");
                ArrayNode array = JsonNodeFactory.instance.arrayNode();
                for (int index = 0; index < value.size(); index++) {
                    array.add(map(value.get(index), field.items(), sourceBase + field.source() + "/" + index,
                            targetBase + field.target() + "/" + index));
                }
                yield array;
            }
        };
    }

    private static BigDecimal withinNumberBudget(BigDecimal decimal) {
        // The shared guard checks precision/scale before expansion, including before integer materialization.
        try {
            JsonContractSupport.canonicalJson(JsonNodeFactory.instance.numberNode(decimal));
        } catch (IllegalArgumentException resourceLimit) {
            throw new MappingResourceLimitException();
        }
        return decimal;
    }

    private static final class MappingResourceLimitException extends IllegalArgumentException {
        private MappingResourceLimitException() { super("mapping numeric resource budget exceeded"); }
    }

    private void problem(String code, String path, String message) {
        problems.add(new FileParseTransformEngine.Problem(code, path, message, true, null));
    }
}
