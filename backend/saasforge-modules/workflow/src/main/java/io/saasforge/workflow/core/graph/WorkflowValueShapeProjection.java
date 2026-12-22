package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Two static views of the same tree; neither inspects nor mutates runtime payloads. */
public final class WorkflowValueShapeProjection {
    private WorkflowValueShapeProjection() {
    }

    public static List<WorkflowDataField> scalarFields(ObjectShape root) {
        WorkflowValueShape.requireContractRoot(root);
        return scalarFieldsAfterStructuralCheck(root);
    }

    static List<WorkflowDataField> scalarFieldsAfterStructuralCheck(ObjectShape root) {
        List<WorkflowDataField> fields = new ArrayList<>();
        collect(root, "", new PathState(root.protection(), true, false), fields);
        fields.sort(Comparator.comparing(WorkflowDataField::path));
        return List.copyOf(fields);
    }

    public static Optional<WorkflowDataField> mappingField(ObjectShape root, String relativePath) {
        List<String> segments = WorkflowDataPathSupport.parseRelative(relativePath, "Workflow data path");
        WorkflowValueShape.requireContractRoot(root);
        WorkflowValueShape selected = root;
        PathState state = new PathState(root.protection(), true, false);
        for (String segment : segments) {
            if (!(selected instanceof ObjectShape object)) {
                return Optional.empty();
            }
            Property property = object.properties().get(segment);
            if (property == null) {
                return Optional.empty();
            }
            state = state.child(object, property);
            selected = property.shape();
        }
        return Optional.of(descriptor(relativePath, selected, state, merge(state.protection(), subtreeProtection(selected))));
    }

    static Protection subtreeProtection(WorkflowValueShape shape) {
        return descendants(shape, shape.protection());
    }

    private static void collect(ObjectShape object, String prefix, PathState state, List<WorkflowDataField> fields) {
        for (Map.Entry<String, Property> entry : object.properties().entrySet()) {
            if (!representable(entry.getKey())) {
                continue;
            }
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            WorkflowValueShape child = entry.getValue().shape();
            PathState childState = state.child(object, entry.getValue());
            if (child instanceof ObjectShape nested) {
                collect(nested, path, childState, fields);
            } else if (child instanceof Scalar) {
                add(fields, descriptor(path, child, childState, childState.protection()));
            } else if (child instanceof ListShape list && list.items() instanceof Scalar item && !item.nullable()) {
                add(fields, descriptor(path, child, childState, merge(childState.protection(), item.protection())));
            }
        }
    }

    private static boolean representable(String key) {
        try {
            WorkflowDataPathSupport.validateSegment(key, "Workflow shape key");
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static void add(List<WorkflowDataField> fields, WorkflowDataField field) {
        if (fields.size() == 64) {
            throw new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
        }
        fields.add(field);
    }

    private static WorkflowDataField descriptor(String path, WorkflowValueShape shape, PathState state,
            Protection protection) {
        WorkflowDataType elementType = shape instanceof ListShape list ? type(list.items()) : null;
        return new WorkflowDataField(path, type(shape), elementType, state.required(),
                state.nullableAncestor() || shape.nullable(), protection.classification(),
                protection.exposable(), protection.writable());
    }

    private static WorkflowDataType type(WorkflowValueShape shape) {
        return switch (shape) {
            case Scalar scalar -> scalar.type();
            case ObjectShape ignored -> WorkflowDataType.OBJECT;
            case ListShape ignored -> WorkflowDataType.LIST;
        };
    }

    private static Protection descendants(WorkflowValueShape shape, Protection protection) {
        Protection combined = merge(protection, shape.protection());
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> {
                for (Property property : object.properties().values()) {
                    combined = descendants(property.shape(), combined);
                }
            }
            case ListShape list -> combined = descendants(list.items(), combined);
        }
        return combined;
    }

    private static Protection merge(Protection left, Protection right) {
        WorkflowDataClassification classification = left.classification().ordinal() >= right.classification().ordinal()
                ? left.classification() : right.classification();
        return new Protection(classification, left.exposable() && right.exposable(), left.writable() && right.writable());
    }

    private record PathState(Protection protection, boolean required, boolean nullableAncestor) {
        private PathState child(ObjectShape parent, Property property) {
            return new PathState(merge(protection, property.shape().protection()),
                    required && property.required() && !parent.nullable(), nullableAncestor || parent.nullable());
        }
    }
}
