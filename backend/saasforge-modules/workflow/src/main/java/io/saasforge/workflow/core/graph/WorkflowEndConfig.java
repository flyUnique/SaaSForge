package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record WorkflowEndConfig(Mode mode, List<Field> fields) {
    public enum Mode { PASS_THROUGH, CUSTOM }
    public enum Source { INPUT_FIELD, CONSTANT }
    public record Field(String name, WorkflowDataType type, WorkflowDataType elementType, boolean nullable, Source source,
                        List<String> path, Object value) { }

    public WorkflowEndConfig { fields = List.copyOf(fields); }

    public static WorkflowEndConfig parse(Map<String, Object> config) {
        try { return parseFields(config); }
        catch (ClassCastException | NullPointerException invalid) {
            throw new IllegalArgumentException("Malformed END configuration", invalid);
        }
    }

    private static WorkflowEndConfig parseFields(Map<String, Object> config) {
        Object raw = config.get("end");
        if (raw == null) { return new WorkflowEndConfig(Mode.PASS_THROUGH, List.of()); }
        if (!(raw instanceof Map<?, ?> end)) { throw new IllegalArgumentException("END end must be an object"); }
        Mode mode = Mode.valueOf((String) end.get("mode"));
        Set<String> allowed = mode == Mode.PASS_THROUGH ? Set.of("mode") : Set.of("mode", "fields");
        if (!allowed.containsAll(end.keySet())) { throw new IllegalArgumentException("Unknown END field"); }
        if (mode == Mode.PASS_THROUGH) { return new WorkflowEndConfig(mode, List.of()); }
        if (!(end.get("fields") instanceof List<?> authors) || authors.isEmpty() || authors.size() > 128) {
            throw new IllegalArgumentException("END CUSTOM requires 1 to 128 fields");
        }
        Set<String> names = new HashSet<>();
        List<Field> fields = new ArrayList<>();
        for (Object author : authors) {
            if (!(author instanceof Map<?, ?> field)) { throw new IllegalArgumentException("END field must be an object"); }
            String name = (String) field.get("name");
            WorkflowDataPathSupport.validateSegment(name, "END name");
            if (!names.add(name)) { throw new IllegalArgumentException("Duplicate END output name"); }
            WorkflowDataType type = WorkflowDataType.valueOf((String) field.get("type"));
            WorkflowDataType element = field.get("elementType") == null ? null : WorkflowDataType.valueOf((String) field.get("elementType"));
            if ((type == WorkflowDataType.LIST) != (element != null)) { throw new IllegalArgumentException("END LIST requires elementType"); }
            if (field.containsKey("nullable") && !(field.get("nullable") instanceof Boolean)) {
                throw new IllegalArgumentException("END nullable must be boolean");
            }
            boolean nullable = Boolean.TRUE.equals(field.get("nullable"));
            Source source = Source.valueOf((String) field.get("source"));
            Set<String> keys = source == Source.INPUT_FIELD ? Set.of("name", "type", "elementType", "nullable", "source", "path")
                    : Set.of("name", "type", "elementType", "nullable", "source", "value");
            if (!keys.containsAll(field.keySet())) { throw new IllegalArgumentException("Unknown END output field"); }
            List<String> path = source == Source.INPUT_FIELD ? WorkflowDataPathSupport.parseRelative((String) field.get("path"), "END path") : List.of();
            Object value = field.get("value");
            if (source == Source.CONSTANT) { WorkflowDataValues.requireType(value, type, element, nullable); }
            fields.add(new Field(name, type, element, nullable, source, path, value));
        }
        return new WorkflowEndConfig(mode, fields);
    }

    public Map<String, Object> evaluate(Map<String, Object> input) {
        if (mode == Mode.PASS_THROUGH) { return input; }
        Map<String, Object> output = new LinkedHashMap<>();
        for (Field field : fields) {
            Object value = field.source() == Source.CONSTANT ? field.value() : WorkflowDataValues.read(input, field.path(), true);
            WorkflowDataValues.requireType(value, field.type(), field.elementType(), field.nullable());
            output.put(field.name(), value);
        }
        return JsonValues.immutableJsonMap(output, "END output");
    }

    public boolean requiresInputContract() {
        return fields.stream().anyMatch(field -> field.source() == Source.INPUT_FIELD);
    }

    public void validateInputContract(WorkflowDataSchema input) {
        for (Field field : fields) {
            if (field.source() != Source.INPUT_FIELD) { continue; }
            WorkflowDataField source = input.fields().stream()
                    .filter(candidate -> candidate.path().equals(String.join(".", field.path())))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("END input field is not declared"));
            if (!input.rootExposable() || input.rootClassification().isSensitive()
                    || !source.exposable() || source.classification().isSensitive()) {
                throw new IllegalArgumentException("END input field is not exposable");
            }
            if (!source.required() || source.type() != field.type() || source.elementType() != field.elementType()
                    || source.nullable() && !field.nullable()) {
                throw new IllegalArgumentException("END input type, presence or nullability does not match output");
            }
        }
    }
}
