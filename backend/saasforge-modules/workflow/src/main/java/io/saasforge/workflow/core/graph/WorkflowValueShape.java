package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Finite closed metadata. Source IDs identify facts, not authorization or runtime values. */
public sealed interface WorkflowValueShape
        permits WorkflowValueShape.Scalar, WorkflowValueShape.ObjectShape, WorkflowValueShape.ListShape {
    boolean nullable();
    Protection protection();
    List<String> sourceFactIds();

    record Protection(WorkflowDataClassification classification, boolean exposable, boolean writable) {
        public Protection {
            requireReference(classification);
        }
    }

    record Property(boolean required, WorkflowValueShape shape) {
        public Property {
            requireReference(shape);
        }
    }

    record Scalar(WorkflowDataType type, boolean nullable, Protection protection,
                  List<String> sourceFactIds) implements WorkflowValueShape {
        public Scalar {
            if (type != WorkflowDataType.BOOLEAN && type != WorkflowDataType.NUMBER && type != WorkflowDataType.STRING) {
                throw invalid();
            }
            requireReference(protection);
            sourceFactIds = copyFacts(sourceFactIds);
        }
    }

    record ObjectShape(boolean nullable, Protection protection, List<String> sourceFactIds,
                       Map<String, Property> properties) implements WorkflowValueShape {
        public ObjectShape {
            requireReference(protection);
            sourceFactIds = copyFacts(sourceFactIds);
            requireReference(properties);
            if (properties.size() > 255) {
                throw limit();
            }
            TreeMap<String, Property> sorted = new TreeMap<>();
            for (Map.Entry<String, Property> entry : properties.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isEmpty()) {
                    throw invalid();
                }
                JsonValues.requireValidUtf16(key, "Workflow shape key");
                if (key.getBytes(StandardCharsets.UTF_8).length > 256) {
                    throw invalid();
                }
                requireReference(entry.getValue());
                sorted.put(key, entry.getValue());
            }
            properties = Collections.unmodifiableMap(sorted);
            checkChildren(sourceFactIds, properties.values().stream().map(Property::shape).toList());
        }
    }

    record ListShape(boolean nullable, Protection protection, List<String> sourceFactIds,
                     int minItems, int maxItems, WorkflowValueShape items) implements WorkflowValueShape {
        public ListShape {
            requireReference(protection);
            requireReference(items);
            sourceFactIds = copyFacts(sourceFactIds);
            if (minItems < 0 || minItems > maxItems || maxItems > 512) {
                throw invalid();
            }
            checkChildren(sourceFactIds, List.of(items));
        }
    }

    static ObjectShape requireContractRoot(WorkflowValueShape shape) {
        if (!(shape instanceof ObjectShape root) || root.nullable()) {
            throw invalid();
        }
        WorkflowValueShapeProjection.scalarFieldsAfterStructuralCheck(root);
        return root;
    }

    static Map<String, Object> canonicalValue(WorkflowValueShape shape) {
        requireReference(shape);
        return JsonValues.immutableJsonMap(canonicalShape(shape), "Workflow shape");
    }

    private static Map<String, Object> canonicalShape(WorkflowValueShape shape) {
        Map<String, Object> value = new TreeMap<>();
        value.put("nullable", shape.nullable());
        value.put("protection", new TreeMap<>(Map.of("classification", shape.protection().classification().name(),
                "exposable", shape.protection().exposable(), "writable", shape.protection().writable())));
        value.put("sourceFactIds", shape.sourceFactIds());
        switch (shape) {
            case Scalar scalar -> {
                value.put("kind", "SCALAR");
                value.put("type", scalar.type().name());
            }
            case ObjectShape object -> {
                value.put("kind", "OBJECT");
                Map<String, Object> properties = new LinkedHashMap<>();
                object.properties().forEach((key, property) -> properties.put(key,
                        new TreeMap<>(Map.of("required", property.required(), "shape", canonicalShape(property.shape())))));
                value.put("properties", properties);
            }
            case ListShape list -> {
                value.put("kind", "LIST");
                value.put("minItems", list.minItems());
                value.put("maxItems", list.maxItems());
                value.put("items", canonicalShape(list.items()));
            }
        }
        return value;
    }

    private static List<String> copyFacts(List<String> sourceFactIds) {
        requireReference(sourceFactIds);
        TreeSet<String> sorted = new TreeSet<>();
        for (String fact : sourceFactIds) {
            if (fact == null || !fact.matches("sha256:[0-9a-f]{64}")) {
                throw invalid();
            }
            sorted.add(fact);
            if (sorted.size() > 1024) {
                throw limit();
            }
        }
        return List.copyOf(sorted);
    }

    private static void checkChildren(List<String> sourceFactIds, List<WorkflowValueShape> children) {
        Set<String> facts = new HashSet<>(sourceFactIds);
        int count = 1;
        for (WorkflowValueShape child : children) {
            count = checkSubtree(child, 1, count, facts);
        }
    }

    private static int checkSubtree(WorkflowValueShape shape, int depth, int count, Set<String> facts) {
        // Shared immutable children still consume one occurrence at every structural position.
        if (++count > 256 || depth > 16) {
            throw limit();
        }
        facts.addAll(shape.sourceFactIds());
        if (facts.size() > 1024) {
            throw limit();
        }
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> {
                for (Property property : object.properties().values()) {
                    count = checkSubtree(property.shape(), depth + 1, count, facts);
                }
            }
            case ListShape list -> count = checkSubtree(list.items(), depth + 1, count, facts);
        }
        return count;
    }

    private static void requireReference(Object value) {
        if (value == null) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid workflow value shape");
    }

    private static WorkflowDataContractException limit() {
        return new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }
}
