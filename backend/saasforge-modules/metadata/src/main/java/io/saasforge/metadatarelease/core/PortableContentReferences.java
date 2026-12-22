package io.saasforge.metadatarelease.core;

import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Pure replacement of module-declared reference slots; owning modules validate their complete slot contract. */
public final class PortableContentReferences {
    public enum Kind { ATTACHMENT, BINDING, DEPENDENCY }
    public enum ValueType { TEXT, INTERNAL_ID, OBJECT }
    public record Slot(String logicalKey, String field, String pointer, Kind kind, ValueType valueType) {
        public Slot {
            if (logicalKey == null || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,255}")
                    || field == null || !field.matches("[A-Za-z][A-Za-z0-9]{0,63}") || pointer == null || pointer.length() > 1024
                    || !pointer.isEmpty() && !pointer.startsWith("/") || pointer.matches(".*~(?![01]).*")) throw invalid();
            Objects.requireNonNull(kind); Objects.requireNonNull(valueType); JsonPointer.compile(pointer);
        }
    }
    public record Detached(int schemaVersion, String contentJson, Set<String> jsonFields, List<Slot> slots) {
        public Detached {
            if (schemaVersion != 1) throw invalid();
            jsonFields = java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(jsonFields)); slots = List.copyOf(slots);
            validateSlots(slots);
            var root = decode(contentJson, jsonFields);
            for (var slot : slots) if (!value(root, slot).isNull()) throw invalid();
        }
    }
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();
    private static final PortableArtifactJson CANONICAL = new PortableArtifactJson();
    private PortableContentReferences() { }

    public static Detached detach(String nativeContent, Set<String> jsonFields, List<Slot> slots) {
        validateSlots(slots);
        var root = decode(nativeContent, jsonFields);
        for (var slot : slots) {
            var current = value(root, slot);
            validateValue(slot, current);
            replace(root, slot, NullNode.instance);
        }
        return new Detached(1, encode(root, jsonFields), jsonFields, slots);
    }
    public static String attach(Detached portable, Map<String, ? extends JsonNode> targetValues) {
        Objects.requireNonNull(portable); Objects.requireNonNull(targetValues);
        var required = portable.slots().stream().map(Slot::logicalKey).collect(Collectors.toSet());
        if (!required.equals(targetValues.keySet())) throw invalid();
        var root = decode(portable.contentJson(), portable.jsonFields());
        for (var slot : portable.slots()) {
            if (!value(root, slot).isNull()) throw invalid();
            var target = targetValues.get(slot.logicalKey()); validateValue(slot, target);
            replace(root, slot, target.deepCopy());
        }
        return encode(root, portable.jsonFields());
    }
    private static void validateSlots(List<Slot> slots) {
        Objects.requireNonNull(slots);
        if (slots.size() > 4096) throw invalid();
        var seen = new HashSet<String>();
        var contracts = new HashMap<String, Slot>();
        for (var slot : slots) {
            Objects.requireNonNull(slot);
            var previousContract = contracts.putIfAbsent(slot.logicalKey(), slot);
            if (previousContract != null && (previousContract.kind() != slot.kind() || previousContract.valueType() != slot.valueType())) throw invalid();
            String path = "/" + slot.field() + slot.pointer();
            if (!seen.add(path)) throw invalid();
            for (var previous : seen) if (!previous.equals(path) && (path.startsWith(previous + "/") || previous.startsWith(path + "/"))) throw invalid();
        }
    }
    private static void validateValue(Slot slot, JsonNode value) {
        if (slot.valueType() == ValueType.OBJECT) {
            if (value == null || !value.isObject() || CANONICAL.canonicalJson(value).getBytes(StandardCharsets.UTF_8).length > MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES)
                throw invalid();
            return;
        }
        if (value == null || !value.isTextual() || value.textValue().isBlank() || value.textValue().length() > 4096) throw invalid();
        if (slot.valueType() == ValueType.INTERNAL_ID) {
            if (!value.textValue().matches("[1-9][0-9]{0,18}")) throw invalid();
            try { if (Long.parseLong(value.textValue()) <= 0) throw invalid(); }
            catch (NumberFormatException failure) { throw invalid(); }
        }
    }
    private static ObjectNode decode(String content, Set<String> jsonFields) {
        var root = readRoot(content);
        for (var field : jsonFields) {
            if (field == null || !field.matches("[A-Za-z][A-Za-z0-9]{0,63}") || !root.has(field) || !root.get(field).isTextual()) throw invalid();
            try {
                var node = JSON.readTree(root.get(field).textValue());
                if (node == null || (!node.isObject() && !node.isArray())) throw invalid();
                root.set(field, node);
            } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
        }
        return root;
    }
    private static String encode(ObjectNode root, Set<String> jsonFields) {
        for (var field : jsonFields) root.put(field, CANONICAL.canonicalJson(root.get(field)));
        var content = CANONICAL.canonicalJson(root);
        readRoot(content); return content;
    }
    private static ObjectNode readRoot(String content) {
        if (content == null || content.getBytes(StandardCharsets.UTF_8).length > MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES) throw invalid();
        try {
            var node = JSON.readTree(content);
            if (!(node instanceof ObjectNode object)) throw invalid();
            return object;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static JsonNode value(ObjectNode root, Slot slot) {
        if (!root.has(slot.field())) throw invalid();
        var value = root.get(slot.field()).at(JsonPointer.compile(slot.pointer()));
        if (value.isMissingNode()) throw invalid();
        return value;
    }
    private static void replace(ObjectNode root, Slot slot, JsonNode target) {
        if (slot.pointer().isEmpty()) { root.set(slot.field(), target); return; }
        var pointer = JsonPointer.compile(slot.pointer());
        var parent = root.get(slot.field()).at(pointer.head()); var last = pointer.last();
        if (parent instanceof ObjectNode object && object.has(last.getMatchingProperty())) object.set(last.getMatchingProperty(), target);
        else if (parent instanceof ArrayNode array && last.getMatchingIndex() >= 0 && last.getMatchingIndex() < array.size()) array.set(last.getMatchingIndex(), target);
        else throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("PORTABLE_CONTENT_REFERENCE_INVALID"); }
}
