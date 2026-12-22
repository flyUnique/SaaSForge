package io.saasforge.workflow.core.graph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Shared author grammar and field checks; old callers retain their flat-schema semantics. */
final class WorkflowInputMappingRules {
    private WorkflowInputMappingRules() {
    }

    interface Descriptors {
        Optional<WorkflowDataField> source(String relativePath);
        Optional<WorkflowDataField> target(String relativePath);
        List<WorkflowDataField> requiredTargets();
        boolean rootProjectable();
    }

    static Descriptors flat(WorkflowDataSchema source, WorkflowDataSchema target) {
        Map<String, WorkflowDataField> sources = fields(source);
        Map<String, WorkflowDataField> targets = fields(target);
        return new Descriptors() {
            @Override
            public Optional<WorkflowDataField> source(String path) {
                return Optional.ofNullable(sources.get(path));
            }

            @Override
            public Optional<WorkflowDataField> target(String path) {
                return Optional.ofNullable(targets.get(path));
            }

            @Override
            public List<WorkflowDataField> requiredTargets() {
                return target.fields();
            }

            @Override
            public boolean rootProjectable() {
                return WorkflowInputMappingRules.rootProjectable(source);
            }
        };
    }

    static List<AuthorEntry> parseAuthorEntries(Map<String, Object> authorMap) {
        List<WorkflowEdgeInputMappingValidationException.Problem> problems = new ArrayList<>();
        List<AuthorEntry> valid = new ArrayList<>();
        List<Target> targets = new ArrayList<>();
        for (Map.Entry<?, ?> raw : authorMap.entrySet()) {
            String targetPath = raw.getKey() instanceof String text ? text : null;
            List<String> targetSegments = null;
            if (targetPath == null) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "inputMapping", null));
            } else {
                try {
                    targetSegments = WorkflowDataPathSupport.parseRelative(targetPath, "targetPath");
                    targets.add(new Target(targetPath, targetSegments));
                } catch (IllegalArgumentException exception) {
                    problems.add(problem("WORKFLOW_INPUT_MAPPING_PATH_INVALID", "targetPath", null));
                }
            }
            if (!(raw.getValue() instanceof Map<?, ?> body)
                    || body.size() != 2 || !body.containsKey("source") || !body.containsKey("required")) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "inputMapping", targetSegments == null ? null : targetPath));
                continue;
            }
            Object rawSource = body.get("source");
            Object rawRequired = body.get("required");
            String source = rawSource instanceof String text ? text : null;
            List<String> sourceSegments = null;
            if (source != null) {
                try {
                    sourceSegments = WorkflowDataPathSupport.parseSource(source);
                } catch (IllegalArgumentException exception) {
                    problems.add(problem("WORKFLOW_INPUT_MAPPING_PATH_INVALID", "source", targetSegments == null ? null : targetPath));
                }
            }
            if (source == null || rawRequired == null || rawRequired.getClass() != Boolean.class) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "inputMapping", targetSegments == null ? null : targetPath));
            }
            if (targetSegments != null && sourceSegments != null && rawRequired != null
                    && rawRequired.getClass() == Boolean.class) {
                valid.add(new AuthorEntry(targetPath, targetSegments, sourceSegments, (Boolean) rawRequired));
            }
        }
        for (Target target : targets) {
            if (targets.stream().anyMatch(other -> other != target
                    && WorkflowDataPathSupport.overlaps(target.segments(), other.segments()))) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP", "targetPath", target.path()));
            }
        }
        if (!problems.isEmpty()) {
            throw new WorkflowEdgeInputMappingValidationException(problems);
        }
        return valid;
    }

    static Descriptors tree(WorkflowValueShape.ObjectShape source, WorkflowValueShape.ObjectShape target, List<AuthorEntry> authors) {
        if (!aliasShape(source, authors).equals(target)) throw WorkflowDataContractSources.invalid();
        Map<String, WorkflowDataField> terminals = new HashMap<>();
        for (AuthorEntry author : authors) terminals.put(author.targetPath(),
                WorkflowValueShapeProjection.mappingField(target, author.targetPath()).orElseThrow(WorkflowDataContractSources::invalid));
        List<WorkflowDataField> requiredTargets = authors.stream().map(author -> terminals.get(author.targetPath())).toList();
        return new Descriptors() {
            @Override public Optional<WorkflowDataField> source(String path) { return WorkflowValueShapeProjection.mappingField(source, path); }
            @Override public Optional<WorkflowDataField> target(String path) { return Optional.ofNullable(terminals.get(path)); }
            @Override public List<WorkflowDataField> requiredTargets() { return requiredTargets; }
            @Override public boolean rootProjectable() {
                var protection = WorkflowValueShapeProjection.subtreeProtection(source);
                return protection.exposable() && !protection.classification().isSensitive();
            }
        };
    }

    static WorkflowValueShape.ObjectShape aliasShape(WorkflowValueShape.ObjectShape source, List<AuthorEntry> authors) {
        WorkflowValueShape.requireContractRoot(source);
        Map<String, WorkflowValueShape.Property> properties = new TreeMap<>();
        for (AuthorEntry author : authors) {
            WorkflowDataField descriptor = author.sourceSegments().isEmpty() ? null : WorkflowValueShapeProjection
                    .mappingField(source, String.join(".", author.sourceSegments())).orElseThrow(() ->
                            new WorkflowEdgeInputMappingValidationException(List.of(problem("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN", "source", author.targetPath()))));
            boolean nullable = !(author.required() && (descriptor == null || descriptor.required() && !descriptor.nullable()));
            WorkflowValueShape selected = source;
            WorkflowValueShape.Protection protection = source.protection();
            Set<String> origins = new TreeSet<>(source.sourceFactIds());
            for (String segment : author.sourceSegments()) {
                selected = ((WorkflowValueShape.ObjectShape) selected).properties().get(segment).shape();
                origins.addAll(selected.sourceFactIds());
                WorkflowDataClassification classification = protection.classification().ordinal() >= selected.protection().classification().ordinal()
                        ? protection.classification() : selected.protection().classification();
                protection = new WorkflowValueShape.Protection(classification, protection.exposable() && selected.protection().exposable(),
                        protection.writable() && selected.protection().writable());
            }
            WorkflowValueShape alias = detached(selected, nullable, protection, List.copyOf(origins));
            insertAlias(properties, author.targetSegments(), 0, new WorkflowValueShape.Property(author.required(), alias));
        }
        return WorkflowValueShape.requireContractRoot(new WorkflowValueShape.ObjectShape(false, neutral(), List.of(), properties));
    }

    private static WorkflowValueShape detached(WorkflowValueShape selected, boolean nullable, WorkflowValueShape.Protection protection, List<String> origins) {
        return switch (selected) {
            case WorkflowValueShape.Scalar scalar -> new WorkflowValueShape.Scalar(scalar.type(), nullable, protection, origins);
            case WorkflowValueShape.ObjectShape object -> new WorkflowValueShape.ObjectShape(nullable, protection, origins, object.properties());
            case WorkflowValueShape.ListShape list -> new WorkflowValueShape.ListShape(nullable, protection, origins, list.minItems(), list.maxItems(), list.items());
        };
    }

    private static void insertAlias(Map<String, WorkflowValueShape.Property> properties, List<String> path, int offset, WorkflowValueShape.Property terminal) {
        String key = path.get(offset);
        if (offset == path.size() - 1) {
            if (properties.putIfAbsent(key, terminal) != null) throw WorkflowDataContractSources.invalid();
            return;
        }
        WorkflowValueShape.Property existing = properties.get(key);
        Map<String, WorkflowValueShape.Property> children = existing == null ? new TreeMap<>()
                : new TreeMap<>(((WorkflowValueShape.ObjectShape) existing.shape()).properties());
        insertAlias(children, path, offset + 1, terminal);
        properties.put(key, new WorkflowValueShape.Property(children.values().stream().anyMatch(WorkflowValueShape.Property::required),
                new WorkflowValueShape.ObjectShape(false, neutral(), List.of(), children)));
    }

    private static WorkflowValueShape.Protection neutral() {
        return new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true);
    }

    static WorkflowEdgeInputMapping compileSchemas(
            List<AuthorEntry> authors,
            Descriptors descriptors
    ) {
        Set<String> coveredRequiredTargets = new HashSet<>();
        List<WorkflowEdgeInputMappingValidationException.Problem> problems = new ArrayList<>();
        List<WorkflowEdgeInputMapping.Entry> compiled = new ArrayList<>();

        for (AuthorEntry author : authors) {
            WorkflowDataField target = descriptors.target(author.targetPath()).orElse(null);
            WorkflowDataField source = author.sourceSegments().isEmpty() ? null
                    : descriptors.source(String.join(".", author.sourceSegments())).orElse(null);
            if (target == null) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN", "targetPath", author.targetPath()));
            } else {
                if (target.required() && author.required()) {
                    coveredRequiredTargets.add(target.path());
                }
                if (!target.writable()) {
                    problems.add(problem("WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE", "targetPath", author.targetPath()));
                }
            }
            if (!author.sourceSegments().isEmpty() && source == null) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN", "source", author.targetPath()));
            }
            boolean sourceKnown = author.sourceSegments().isEmpty() || source != null;
            boolean projectable = sourceKnown
                    && (source == null ? descriptors.rootProjectable() : projectable(source));
            if (sourceKnown && !projectable) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE", "source", author.targetPath()));
            }
            if (target == null || (!author.sourceSegments().isEmpty() && source == null)) {
                continue;
            }
            WorkflowDataType sourceType = source == null ? WorkflowDataType.OBJECT : source.type();
            WorkflowDataType sourceElementType = source == null ? null : source.elementType();
            boolean sourceNullable = source != null && source.nullable();
            boolean sourceRequired = source == null || source.required();
            if (sourceType != target.type() || sourceElementType != target.elementType()) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_TYPE_INCOMPATIBLE", "source", author.targetPath()));
            }
            boolean nonNullCompatible = target.nullable() || author.required() && sourceRequired && !sourceNullable;
            if (!nonNullCompatible) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE", "required", author.targetPath()));
            }
            if (projectable && target.writable()
                    && sourceType == target.type() && sourceElementType == target.elementType() && nonNullCompatible) {
                compiled.add(new WorkflowEdgeInputMapping.Entry(
                        author.targetSegments(), author.sourceSegments(), author.required(),
                        sourceType, sourceElementType, sourceNullable,
                        target.type(), target.elementType(), target.nullable()
                ));
            }
        }
        for (WorkflowDataField field : descriptors.requiredTargets()) {
            if (field.required() && !coveredRequiredTargets.contains(field.path())) {
                problems.add(problem("WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING", "required", field.path()));
            }
        }
        if (!problems.isEmpty()) {
            throw new WorkflowEdgeInputMappingValidationException(problems);
        }
        return new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, compiled);
    }

    private static Map<String, WorkflowDataField> fields(WorkflowDataSchema schema) {
        Map<String, WorkflowDataField> result = new HashMap<>();
        for (WorkflowDataField field : schema.fields()) {
            result.put(field.path(), field);
        }
        return result;
    }

    private static boolean rootProjectable(WorkflowDataSchema schema) {
        return schema.rootExposable() && !schema.rootClassification().isSensitive()
                && schema.fields().stream().allMatch(WorkflowInputMappingRules::projectable);
    }

    private static boolean projectable(WorkflowDataField field) {
        return field.exposable() && !field.classification().isSensitive();
    }

    private static WorkflowEdgeInputMappingValidationException.Problem problem(
            String code,
            String field,
            String target
    ) {
        String message = switch (code) {
            case "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID" -> "Input mapping entry is invalid";
            case "WORKFLOW_INPUT_MAPPING_PATH_INVALID" -> "Input mapping path is invalid";
            case "WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP" -> "Input mapping target paths overlap";
            case "WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN" -> "Input mapping source path is unavailable";
            case "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN" -> "Input mapping target path is unavailable";
            case "WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE" -> "Input mapping source is not exposable";
            case "WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE" -> "Input mapping target is not writable";
            case "WORKFLOW_INPUT_MAPPING_TYPE_INCOMPATIBLE" -> "Input mapping types are incompatible";
            case "WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE" -> "Input mapping nullability is incompatible";
            case "WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING" -> "Required input mapping target is missing";
            default -> throw new IllegalArgumentException("unknown mapping problem code");
        };
        return new WorkflowEdgeInputMappingValidationException.Problem(code, message, field, target);
    }

    record AuthorEntry(String targetPath, List<String> targetSegments, List<String> sourceSegments, boolean required) {
    }

    private record Target(String path, List<String> segments) {
    }
}
