package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Pure declaration attestation at the already-constructed snapshot boundary, not execution authority. */
public final class WorkflowStartInputContractAttestor {
    private static final Set<String> PROPOSAL_KEYS = Set.of("schemaVersion", "mode", "fields");
    private static final Set<String> FIELD_KEYS = Set.of("path", "type", "required", "nullable");
    private static final Set<String> LIST_FIELD_KEYS = Set.of("path", "type", "required", "nullable", "elementType");
    private static final Set<String> RESERVED = Set.of("appid", "tenantid", "sourceappid", "principalid", "actorid",
            "sessionid", "permission", "permissions", "role", "roles", "createdby", "updatedby", "reviewedby",
            "securitycontext", "password", "accesstoken", "refreshtoken", "secret", "credential");
    private static final Set<String> RESERVED_ROOTS = Set.of("workflow", "variables", "evaluation");
    private static final Protection CALLER_PROTECTION = new Protection(WorkflowDataClassification.NORMAL, true, true);
    private final WorkflowTemplateContentHasher hasher;

    public WorkflowStartInputContractAttestor(WorkflowTemplateContentHasher hasher) {
        this.hasher = Objects.requireNonNull(hasher, "hasher must not be null");
    }

    public Attestation attest(WorkflowTemplate immutableSnapshot) {
        WorkflowDataContractOwner owner = WorkflowDataContractOwner.from(immutableSnapshot);
        WorkflowNodeTemplate start = findStart(immutableSnapshot);
        if (!start.config().containsKey("startInput")) {
            throw new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_START_INPUT_CONTRACT_REQUIRED);
        }
        if (!(start.config().get("startInput") instanceof Map<?, ?> proposal)
                || !proposal.keySet().equals(PROPOSAL_KEYS)) {
            throw invalid();
        }
        Mode mode;
        try {
            if (WorkflowConditionValues.integer32(proposal.get("schemaVersion")) != 1
                    || !(proposal.get("mode") instanceof String text)) {
                throw invalid();
            }
            mode = Mode.valueOf(text);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            throw invalid();
        }
        if (!(proposal.get("fields") instanceof List<?> rawFields)) {
            throw invalid();
        }
        if (rawFields.size() > 64) {
            throw limit();
        }
        if (mode == Mode.EMPTY && !rawFields.isEmpty() || mode == Mode.DECLARED && rawFields.isEmpty()) {
            throw invalid();
        }
        List<DeclaredField> fields = new ArrayList<>();
        for (Object raw : rawFields) {
            DeclaredField field = parseField(raw);
            for (DeclaredField existing : fields) {
                if (existing.segments().equals(field.segments())
                        || WorkflowDataPathSupport.overlaps(existing.segments(), field.segments())) {
                    throw invalid();
                }
            }
            fields.add(field);
        }
        fields.sort(Comparator.comparing(DeclaredField::path));
        Map<String, Object> canonicalProposal = JsonValues.immutableJsonMap(new TreeMap<>(Map.of(
                "schemaVersion", 1, "mode", mode.name(), "fields", fields.stream().map(DeclaredField::canonicalValue).toList())),
                "Workflow START proposal");
        if (hasher.canonicalJsonBytes(canonicalProposal).length > 16384) {
            throw limit();
        }
        CallerInputSourceFact fact = new CallerInputSourceFact(start.nodeKey(), hasher.canonicalJsonDigest(canonicalProposal));
        String factId = hasher.canonicalJsonDigest(fact.canonicalValue());
        Trie root = new Trie();
        for (DeclaredField field : fields) {
            Trie current = root;
            for (String segment : field.segments()) {
                current = current.children.computeIfAbsent(segment, ignored -> new Trie());
                current.required |= field.required();
            }
            current.field = field;
        }
        ObjectShape shape = objectShape(root, List.of(factId));
        List<WorkflowDataField> projection = WorkflowValueShapeProjection.scalarFields(shape);
        return new Attestation(owner, mode, fact, factId, shape, WorkflowDataLimits.startInput(), projection);
    }

    private static WorkflowNodeTemplate findStart(WorkflowTemplate snapshot) {
        if (snapshot.flowMode() != WorkflowFlowMode.GRAPH) {
            throw invalid();
        }
        if (snapshot.nodes().size() > 256) {
            throw limit();
        }
        WorkflowNodeTemplate selected = null;
        for (WorkflowNodeTemplate node : snapshot.nodes()) {
            if (node.nodeType() == WorkflowNodeType.START) {
                if (selected != null) {
                    throw invalid();
                }
                selected = node;
            }
        }
        if (selected == null) {
            throw invalid();
        }
        try {
            requireNodeKey(selected.nodeKey());
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        return selected;
    }

    private static DeclaredField parseField(Object raw) {
        // Check every key before touching values; opaque configuration leaves are never encoded here.
        if (!(raw instanceof Map<?, ?> field) || !field.keySet().containsAll(FIELD_KEYS)
                || !LIST_FIELD_KEYS.containsAll(field.keySet())) {
            throw invalid();
        }
        if (!(field.get("path") instanceof String path) || !(field.get("type") instanceof String typeText)
                || !(field.get("required") instanceof Boolean required) || !(field.get("nullable") instanceof Boolean nullable)) {
            throw invalid();
        }
        WorkflowDataType type = declaredType(typeText);
        WorkflowDataType elementType = null;
        if (type == WorkflowDataType.LIST) {
            if (!field.keySet().equals(LIST_FIELD_KEYS) || !(field.get("elementType") instanceof String elementText)) {
                throw invalid();
            }
            elementType = declaredType(elementText);
            if (elementType == WorkflowDataType.LIST) {
                throw invalid();
            }
        } else if (!field.keySet().equals(FIELD_KEYS)) {
            throw invalid();
        }
        List<String> segments;
        try {
            segments = WorkflowDataPathSupport.parseRelative(path, "Workflow START path");
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (path.length() > 256 || segments.size() > 8 || segments.stream().anyMatch(segment -> segment.length() > 64)) {
            throw limit();
        }
        for (int index = 0; index < segments.size(); index++) {
            // parseRelative has already restricted these segments to ASCII identifiers.
            String normalized = segments.get(index).toLowerCase(Locale.ROOT).replace("_", "");
            if (RESERVED.contains(normalized) || index == 0 && RESERVED_ROOTS.contains(normalized)) {
                throw invalid();
            }
        }
        return new DeclaredField(path, segments, type, elementType, required, nullable);
    }

    private static WorkflowDataType declaredType(String value) {
        return switch (value) {
            case "BOOLEAN" -> WorkflowDataType.BOOLEAN;
            case "NUMBER" -> WorkflowDataType.NUMBER;
            case "STRING" -> WorkflowDataType.STRING;
            case "LIST" -> WorkflowDataType.LIST;
            default -> throw invalid();
        };
    }

    private static ObjectShape objectShape(Trie trie, List<String> sourceIds) {
        Map<String, Property> properties = new TreeMap<>();
        trie.children.forEach((key, child) -> {
            WorkflowValueShape shape;
            if (child.field == null) {
                shape = objectShape(child, sourceIds);
            } else if (child.field.type() == WorkflowDataType.LIST) {
                shape = new ListShape(child.field.nullable(), CALLER_PROTECTION, sourceIds, 0, 128,
                        new Scalar(child.field.elementType(), false, CALLER_PROTECTION, sourceIds));
            } else {
                shape = new Scalar(child.field.type(), child.field.nullable(), CALLER_PROTECTION, sourceIds);
            }
            properties.put(key, new Property(child.required, shape));
        });
        return new ObjectShape(false, CALLER_PROTECTION, sourceIds, properties);
    }

    private static void requireNodeKey(String nodeKey) {
        if (nodeKey == null || nodeKey.isBlank()) {
            throw new IllegalArgumentException("Invalid workflow caller input fact");
        }
        JsonValues.requireValidUtf16(nodeKey, "Workflow node key");
    }

    private static WorkflowDataContractException invalid() {
        return new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_START_INPUT_CONTRACT_INVALID);
    }

    private static WorkflowDataContractException limit() {
        return new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }

    public enum Mode { EMPTY, DECLARED }

    public record CallerInputSourceFact(String nodeKey, String proposalDigest) {
        public CallerInputSourceFact {
            requireNodeKey(nodeKey);
            if (proposalDigest == null || !proposalDigest.matches("sha256:[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid workflow caller input fact");
            }
        }

        public Map<String, Object> canonicalValue() {
            return JsonValues.immutableJsonMap(new TreeMap<>(Map.of("kind", "CALLER_INPUT", "nodeKey", nodeKey,
                    "attestationVersion", "START_INPUT_V1", "proposalDigest", proposalDigest)), "Workflow caller input fact");
        }
    }

    public static final class Attestation {
        private final WorkflowDataContractOwner owner;
        private final Mode mode;
        private final CallerInputSourceFact sourceFact;
        private final String sourceFactId;
        private final ObjectShape shape;
        private final WorkflowDataLimits limits;
        private final List<WorkflowDataField> projection;

        private Attestation(WorkflowDataContractOwner owner, Mode mode, CallerInputSourceFact sourceFact,
                String sourceFactId, ObjectShape shape, WorkflowDataLimits limits, List<WorkflowDataField> projection) {
            this.owner = owner;
            this.mode = mode;
            this.sourceFact = sourceFact;
            this.sourceFactId = sourceFactId;
            this.shape = shape;
            this.limits = limits;
            this.projection = List.copyOf(projection);
        }

        public WorkflowDataContractOwner owner() { return owner; }
        public Mode mode() { return mode; }
        public CallerInputSourceFact sourceFact() { return sourceFact; }
        public String sourceFactId() { return sourceFactId; }
        public ObjectShape shape() { return shape; }
        public WorkflowDataLimits limits() { return limits; }
        public List<WorkflowDataField> projection() { return projection; }
    }

    private record DeclaredField(String path, List<String> segments, WorkflowDataType type,
                                 WorkflowDataType elementType, boolean required, boolean nullable) {
        private Map<String, Object> canonicalValue() {
            Map<String, Object> value = new TreeMap<>(Map.of("path", path, "type", type.name(),
                    "required", required, "nullable", nullable));
            if (type == WorkflowDataType.LIST) {
                value.put("elementType", elementType.name());
            }
            return value;
        }
    }

    private static final class Trie {
        private final Map<String, Trie> children = new TreeMap<>();
        private boolean required;
        private DeclaredField field;
    }
}
