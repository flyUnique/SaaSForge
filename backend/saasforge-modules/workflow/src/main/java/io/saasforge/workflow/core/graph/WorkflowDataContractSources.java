package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.runtime.WorkflowDeclaredLoopReducer;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/** Content-addressed source metadata. A fact or binding never grants execution authority. */
public final class WorkflowDataContractSources {
    private static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();

    private WorkflowDataContractSources() {
    }

    public sealed interface Fact permits CallerInput, Envelope, RegisteredProducer {
        String nodeKey();
        Map<String, Object> canonicalValue();
    }

    public record CallerInput(WorkflowStartInputContractAttestor.CallerInputSourceFact value) implements Fact {
        public CallerInput { require(value); }
        @Override public String nodeKey() { return value.nodeKey(); }
        @Override public Map<String, Object> canonicalValue() { return value.canonicalValue(); }
    }

    public record Envelope(String nodeKey, EnvelopeVersion envelopeVersion) implements Fact {
        public Envelope { requireKey(nodeKey); require(envelopeVersion); }
        @Override public Map<String, Object> canonicalValue() {
            return sorted(Map.of("kind", "WORKFLOW_ENVELOPE", "nodeKey", nodeKey, "envelopeVersion", envelopeVersion.name()));
        }
    }

    public record RegisteredProducer(String nodeKey, String producerBindingId, String reducerBindingId,
                                     ClassificationNamespace classificationNamespace, String sourceLabel) implements Fact {
        public RegisteredProducer {
            requireKey(nodeKey);
            require(classificationNamespace);
            if ((producerBindingId == null) == (reducerBindingId == null)) throw invalid();
            requireDigest(producerBindingId == null ? reducerBindingId : producerBindingId);
            Set<String> labels = classificationNamespace == ClassificationNamespace.AGENT
                    ? Set.of("PUBLIC", "INTERNAL", "CONFIDENTIAL", "RESTRICTED")
                    : Set.of("NORMAL", "PERSONAL", "SENSITIVE", "RESTRICTED");
            if (sourceLabel == null || !labels.contains(sourceLabel)) throw invalid();
        }
        @Override public Map<String, Object> canonicalValue() {
            Map<String, Object> result = new TreeMap<>();
            result.put("kind", "REGISTERED_PRODUCER"); result.put("nodeKey", nodeKey);
            result.put("producerBindingId", producerBindingId); result.put("reducerBindingId", reducerBindingId);
            result.put("classificationNamespace", classificationNamespace.name()); result.put("sourceLabel", sourceLabel);
            return sorted(result);
        }
    }

    public enum ClassificationNamespace { WORKFLOW, AGENT }
    public enum EnvelopeVersion { JOIN_SUMMARY_V1, LOOP_COLLECT_V1, LOOP_REDUCE_V1,
        TOOL_RESULT_V1, APPROVAL_RESULT_V1, FORM_RESULT_V1, SIGNAL_RESULT_V1, HTTP_RESULT_V1 }

    public record ProducerBinding(Long appId, Long tenantId, Long resourceId, Long resourceVersionId,
                                  String code, int version, String contentHash) {
        public ProducerBinding {
            positiveId(appId); positiveId(resourceId); positiveId(resourceVersionId);
            if (tenantId != null) positiveId(tenantId);
            requireText(code);
            if (version <= 0 || contentHash == null || !contentHash.matches("[0-9a-f]{64}")) throw invalid();
        }
        public Map<String, Object> canonicalValue() {
            Map<String, Object> result = new TreeMap<>();
            result.put("family", "AGENT_CAPABILITY"); result.put("bindingVersion", 1);
            result.put("appId", appId.toString()); result.put("tenantId", tenantId == null ? null : tenantId.toString());
            result.put("resourceId", resourceId.toString()); result.put("resourceVersionId", resourceVersionId.toString());
            result.put("code", code); result.put("version", version); result.put("contentHash", contentHash);
            return sorted(result);
        }
    }

    public record ReducerBinding(WorkflowLoopReducerContract declaration, String outputShapeDigest,
                                 String acceptedIterationShapeDigest) {
        public ReducerBinding {
            require(declaration); requireDigest(outputShapeDigest); requireDigest(acceptedIterationShapeDigest);
            if (!HASHER.valueShapeDigest(declaration.outputShape()).equals(outputShapeDigest)
                    || !HASHER.valueShapeDigest(declaration.acceptedIterationShape()).equals(acceptedIterationShapeDigest)) throw invalid();
        }
        public static ReducerBinding from(WorkflowDeclaredLoopReducer entry) {
            require(entry);
            return new ReducerBinding(entry.contract(), entry.outputShapeDigest(), entry.acceptedIterationShapeDigest());
        }
        public Map<String, Object> canonicalValue() {
            Map<String, Object> value = new TreeMap<>();
            value.put("family", "WORKFLOW_LOOP_REDUCER"); value.put("bindingVersion", 1);
            value.put("reducerKey", declaration.reducerKey()); value.put("declarationVersion", declaration.declarationVersion());
            value.put("contentHash", declaration.contentHash());
            value.put("outputShape", WorkflowValueShape.canonicalValue(declaration.outputShape()));
            value.put("acceptedIterationShape", WorkflowValueShape.canonicalValue(declaration.acceptedIterationShape()));
            value.put("limits", limitsValue(declaration.limits()));
            value.put("outputShapeDigest", outputShapeDigest); value.put("acceptedIterationShapeDigest", acceptedIterationShapeDigest);
            return sorted(value);
        }
    }

    public record Catalog(Map<String, Fact> sourceFacts, Map<String, ProducerBinding> producerBindings,
                          Map<String, ReducerBinding> reducerBindings) {
        public Catalog {
            require(sourceFacts); require(producerBindings); require(reducerBindings);
            if (sourceFacts.size() > 1024 || producerBindings.size() > 1024 || reducerBindings.size() > 1024) throw limit();
            // Count before canonicalizing the complete catalog or copying its contents.
            Budget budget = new Budget();
            budget.value(Map.of("sourceFacts", sourceFacts, "producerBindings", producerBindings, "reducerBindings", reducerBindings));
            sourceFacts = copyIds(sourceFacts, value -> factId(value, HASHER));
            producerBindings = copyIds(producerBindings, value -> producerBindingId(value, HASHER));
            reducerBindings = copyIds(reducerBindings, value -> reducerBindingId(value, HASHER));
            Set<String> producers = new TreeSet<>();
            Set<String> reducers = new TreeSet<>();
            for (Fact fact : sourceFacts.values()) {
                if (fact instanceof RegisteredProducer registered) {
                    if (registered.producerBindingId() != null) producers.add(registered.producerBindingId());
                    if (registered.reducerBindingId() != null) reducers.add(registered.reducerBindingId());
                }
            }
            if (!producers.equals(producerBindings.keySet()) || !reducers.equals(reducerBindings.keySet())) throw invalid();
        }
        public Map<String, Object> canonicalValue() {
            return sorted(Map.of("sourceFacts", values(sourceFacts, Fact::canonicalValue),
                    "producerBindings", values(producerBindings, ProducerBinding::canonicalValue),
                    "reducerBindings", values(reducerBindings, ReducerBinding::canonicalValue)));
        }
    }

    public static String factId(Fact fact, WorkflowTemplateContentHasher hasher) {
        require(fact); require(hasher); new Budget().value(fact);
        return hasher.canonicalJsonDigest(fact.canonicalValue());
    }

    public static String producerBindingId(ProducerBinding binding, WorkflowTemplateContentHasher hasher) {
        require(binding); require(hasher); new Budget().value(binding);
        return hasher.canonicalJsonDigest(binding.canonicalValue());
    }

    public static String reducerBindingId(ReducerBinding binding, WorkflowTemplateContentHasher hasher) {
        require(binding); require(hasher); new Budget().value(binding);
        return hasher.canonicalJsonDigest(binding.canonicalValue());
    }

    static Set<String> validateOrigins(WorkflowValueShape shape, Catalog catalog, boolean requireEveryPosition) {
        Set<String> found = new TreeSet<>();
        origins(shape, catalog, Set.of(), new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true),
                requireEveryPosition, found);
        return found;
    }

    private static void origins(WorkflowValueShape shape, Catalog catalog, Set<String> inherited,
            WorkflowValueShape.Protection parent, boolean requireEveryPosition, Set<String> found) {
        Set<String> effective = new TreeSet<>(inherited);
        effective.addAll(shape.sourceFactIds()); found.addAll(shape.sourceFactIds());
        WorkflowDataClassification classification = parent.classification().ordinal() >= shape.protection().classification().ordinal()
                ? parent.classification() : shape.protection().classification();
        var protection = new WorkflowValueShape.Protection(classification,
                parent.exposable() && shape.protection().exposable(), parent.writable() && shape.protection().writable());
        if (requireEveryPosition && effective.isEmpty()) throw invalid();
        for (String id : effective) {
            Fact fact = catalog.sourceFacts().get(id);
            if (fact == null || classification.ordinal() < minimum(fact).ordinal()) throw invalid();
        }
        switch (shape) {
            case WorkflowValueShape.Scalar ignored -> { }
            case WorkflowValueShape.ObjectShape object -> object.properties().values().forEach(property ->
                    origins(property.shape(), catalog, effective, protection, requireEveryPosition, found));
            case WorkflowValueShape.ListShape list -> origins(list.items(), catalog, effective, protection, requireEveryPosition, found);
        }
    }

    private static WorkflowDataClassification minimum(Fact fact) {
        if (!(fact instanceof RegisteredProducer producer)) return WorkflowDataClassification.NORMAL;
        if (producer.classificationNamespace() == ClassificationNamespace.WORKFLOW) return WorkflowDataClassification.valueOf(producer.sourceLabel());
        return switch (producer.sourceLabel()) {
            case "PUBLIC" -> WorkflowDataClassification.NORMAL;
            case "INTERNAL", "CONFIDENTIAL" -> WorkflowDataClassification.SENSITIVE;
            case "RESTRICTED" -> WorkflowDataClassification.RESTRICTED;
            default -> throw invalid();
        };
    }

    static Map<String, Object> limitsValue(WorkflowDataLimits limits) {
        return sorted(Map.of("maxBytes", limits.maxBytes(), "maxDepth", limits.maxDepth(), "maxEntries", limits.maxEntries(),
                "maxStringBytes", limits.maxStringBytes(), "maxNumberChars", limits.maxNumberChars()));
    }

    static void requireDigest(String value) {
        if (value == null || !value.matches("sha256:[0-9a-f]{64}")) throw invalid();
    }

    static void requireKey(String value) {
        if (value == null || value.isBlank()) throw invalid();
        try { JsonValues.requireValidUtf16(value, "Workflow metadata key"); }
        catch (IllegalArgumentException exception) { throw invalid(); }
        new Budget().value(value);
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank() || value.length() > 256) throw invalid();
        requireKey(value);
        if (value.getBytes(StandardCharsets.UTF_8).length > 256) throw invalid();
    }

    private static void positiveId(Long value) { if (value == null || value <= 0) throw invalid(); }
    static void require(Object value) { if (value == null) throw invalid(); }
    static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid workflow data contract metadata"); }
    static WorkflowDataContractException limit() {
        return new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }

    static <T> Map<String, T> sorted(Map<String, T> source) { return Collections.unmodifiableMap(new TreeMap<>(source)); }

    private static <T> Map<String, T> copyIds(Map<String, T> source, Function<T, String> identifier) {
        for (Map.Entry<String, T> entry : source.entrySet()) {
            requireDigest(entry.getKey()); require(entry.getValue());
            if (!entry.getKey().equals(identifier.apply(entry.getValue()))) throw invalid();
        }
        return sorted(source);
    }

    private static <T> Map<String, Object> values(Map<String, T> source, Function<T, Map<String, Object>> canonical) {
        Map<String, Object> result = new TreeMap<>();
        source.forEach((id, value) -> result.put(id, canonical.apply(value)));
        return sorted(result);
    }

    /** Counts canonical tokens without constructing a full JSON tree or a second JSON emitter. */
    static final class Budget {
        private static final int MAX_BYTES = 1048576;
        private final IdentityHashMap<Object, Boolean> active = new IdentityHashMap<>();
        private int bytes;

        void add(long count) {
            if (count < 0 || count > MAX_BYTES - bytes) throw limit();
            bytes += (int) count;
        }

        void object(int size, Runnable entries) {
            add(2L + Math.max(0, size - 1)); entries.run();
        }

        void member(String key, Object value) { value(key); add(1); value(value); }

        void value(Object value) { value(value, 0); }

        private void value(Object value, int depth) {
            if (depth > 64) throw limit();
            if (value == null) { add(4); return; }
            if (value instanceof String text) { string(text); return; }
            if (value instanceof Boolean) { add(Boolean.TRUE.equals(value) ? 4 : 5); return; }
            if (value instanceof WorkflowValueShape shape) { value(shapeView(shape), depth); return; }
            if (value instanceof WorkflowValueShape.Property property) { value(Map.of("required", property.required(), "shape", property.shape()), depth); return; }
            if (value instanceof WorkflowValueShape.Protection protection) {
                value(Map.of("classification", protection.classification().name(), "exposable", protection.exposable(), "writable", protection.writable()), depth); return;
            }
            if (value instanceof WorkflowDataLimits limits) { value(limitsValue(limits), depth); return; }
            if (value instanceof Fact fact) { value(fact.canonicalValue(), depth); return; }
            if (value instanceof ProducerBinding binding) { value(binding.canonicalValue(), depth); return; }
            if (value instanceof ReducerBinding binding) { value(binding.canonicalValue(), depth); return; }
            if (value instanceof Catalog catalog) {
                value(Map.of("sourceFacts", catalog.sourceFacts(), "producerBindings", catalog.producerBindings(),
                        "reducerBindings", catalog.reducerBindings()), depth); return;
            }
            if (value instanceof Number number) { number(number); return; }
            if (value instanceof Map<?, ?> map) {
                enter(map);
                try {
                    add(2L + Math.max(0, map.size() - 1));
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (!(entry.getKey() instanceof String key)) throw invalid();
                        string(key); add(1); value(entry.getValue(), depth + 1);
                    }
                } finally { active.remove(map); }
                return;
            }
            if (value instanceof List<?> list) {
                enter(list);
                try { add(2L + Math.max(0, list.size() - 1)); for (Object item : list) value(item, depth + 1); }
                finally { active.remove(list); }
                return;
            }
            throw invalid();
        }

        private void string(String value) {
            if (value.length() > MAX_BYTES - bytes) throw limit();
            try { JsonValues.requireValidUtf16(value, "Workflow metadata text"); }
            catch (IllegalArgumentException exception) { throw invalid(); }
            add(2);
            // Scalar chunks reuse the exact existing escaping/UTF-8 encoder, without a large allocation.
            for (int start = 0; start < value.length();) {
                int end = Math.min(start + 256, value.length());
                if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
                add(HASHER.canonicalJsonBytes(value.substring(start, end)).length - 2L);
                start = end;
            }
        }

        private void number(Number number) {
            try {
                BigInteger coefficient = number instanceof BigInteger integer ? integer
                        : number instanceof BigDecimal decimal ? decimal.stripTrailingZeros().unscaledValue() : null;
                if (coefficient != null && ((long) Math.max(0, coefficient.abs().bitLength() - 1) * 30102 / 100000) > MAX_BYTES - bytes) throw limit();
                add(HASHER.canonicalJsonBytes(number).length);
            } catch (IllegalArgumentException | ArithmeticException exception) { throw invalid(); }
        }

        private void enter(Object container) { if (active.put(container, Boolean.TRUE) != null) throw invalid(); }

        private Map<String, Object> shapeView(WorkflowValueShape shape) {
            Map<String, Object> value = new TreeMap<>();
            value.put("nullable", shape.nullable()); value.put("protection", shape.protection()); value.put("sourceFactIds", shape.sourceFactIds());
            switch (shape) {
                case WorkflowValueShape.Scalar scalar -> { value.put("kind", "SCALAR"); value.put("type", scalar.type().name()); }
                case WorkflowValueShape.ObjectShape object -> { value.put("kind", "OBJECT"); value.put("properties", object.properties()); }
                case WorkflowValueShape.ListShape list -> {
                    value.put("kind", "LIST"); value.put("minItems", list.minItems()); value.put("maxItems", list.maxItems()); value.put("items", list.items());
                }
            }
            return value;
        }
    }
}
