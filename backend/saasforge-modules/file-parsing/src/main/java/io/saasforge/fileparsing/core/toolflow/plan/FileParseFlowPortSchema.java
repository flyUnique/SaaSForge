package io.saasforge.fileparsing.core.toolflow.plan;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A closed, statically comparable subset of JSON Schema for flow ports. */
public record FileParseFlowPortSchema(JsonNode schema) {
    private static final Set<String> KEYWORDS = Set.of("type", "properties", "required", "additionalProperties",
            "items", "minItems", "maxItems", "minLength", "maxLength", "minimum", "maximum", "exclusiveMinimum",
            "exclusiveMaximum", "multipleOf", "enum", "const", "pattern", "format", "title", "description",
            "$schema", "oneOf", "x-flow-port", "x-flow-collect-outcomes", "x-data-classification");
    private static final Set<String> TYPES = Set.of("object", "array", "boolean", "number", "integer", "string", "null");
    private static final Set<String> PORTS = Set.of("JSON", "ARTIFACT_REF", "PAGE_REF", "GROUP_REF", "REGION_REF",
            "PAGE_MANIFEST", "GROUP_MANIFEST", "REGION_MANIFEST", "OUTCOME_COLLECTION");

    public FileParseFlowPortSchema {
        schema = FileParseFlowContracts.schema(schema);
        validateShape(schema);
        SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(schema);
    }

    @Override public JsonNode schema() { return schema.deepCopy(); }
    @JsonIgnore public String type() { return nonNullType(schema); }
    @JsonIgnore public boolean nullable() { return "null".equals(type()) || schema.path("type").isArray(); }
    @JsonIgnore public String port() { return schema.path("x-flow-port").asString("JSON"); }
    @JsonIgnore public String classification() { return schema.path("x-data-classification").asString("INTERNAL"); }
    @JsonIgnore public int maximumItems() { return schema.path("maxItems").asInt(-1); }
    @JsonIgnore public boolean collectOutcomesAllowed() { return schema.path("x-flow-collect-outcomes").asBoolean(false); }
    @JsonIgnore public boolean trusted() { return !"JSON".equals(port()) && !"OUTCOME_COLLECTION".equals(port()); }
    @JsonIgnore public Map<String, FileParseFlowPortSchema> properties() {
        var result = new LinkedHashMap<String, FileParseFlowPortSchema>();
        for (var entry : schema.path("properties").properties()) result.put(entry.getKey(), new FileParseFlowPortSchema(entry.getValue()));
        return Map.copyOf(result);
    }
    @JsonIgnore public Set<String> required() {
        var result = new LinkedHashSet<String>();
        for (var value : schema.path("required")) result.add(value.stringValue());
        return Set.copyOf(result);
    }
    @JsonIgnore public FileParseFlowPortSchema items() {
        if (!"array".equals(type())) throw new IllegalArgumentException("array port required");
        return new FileParseFlowPortSchema(schema.path("items"));
    }

    public void validateValue(JsonNode value) {
        FileParseFlowContracts.json(value, 20971520);
        if (!SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(schema).validate(value).isEmpty()) {
            throw new IllegalArgumentException("value does not satisfy the declared flow port");
        }
    }

    public Resolved at(String pointer) {
        FileParseFlowContracts.pointer(pointer);
        FileParseFlowPortSchema current = this;
        boolean requiredValue = true;
        if (!pointer.isEmpty()) for (String escaped : pointer.substring(1).split("/", -1)) {
            String token = escaped.replace("~1", "/").replace("~0", "~");
            requiredValue &= !current.nullable();
            if ("object".equals(current.type())) {
                requiredValue &= current.required().contains(token);
                var next = current.properties().get(token);
                if (next == null) throw new IllegalArgumentException("reference is outside declared port properties");
                current = next;
            } else if ("array".equals(current.type()) && token.matches("0|[1-9][0-9]{0,4}")) {
                int index = Integer.parseInt(token);
                if (current.maximumItems() >= 0 && index >= current.maximumItems()) throw new IllegalArgumentException("array reference exceeds declared bounds");
                requiredValue &= index < current.schema.path("minItems").asInt(0);
                current = current.items();
            } else {
                throw new IllegalArgumentException("reference cannot traverse this port");
            }
        }
        return new Resolved(current, requiredValue);
    }

    public boolean accepts(FileParseFlowPortSchema producer) {
        if (!"JSON".equals(port()) && !port().equals(producer.port()) || !nullable() && producer.nullable()) return false;
        if (producer.schema.has("const")) {
            try { validateValue(producer.schema.path("const")); return "JSON".equals(port()) && !producer.trusted(); }
            catch (IllegalArgumentException exception) { return false; }
        }
        if (!type().equals(producer.type()) && !("number".equals(type()) && "integer".equals(producer.type()))) return false;
        if (schema.has("oneOf") && !nonNullAlternatives(schema).equals(nonNullAlternatives(producer.schema))) {
            // A closed producer may provide one uniquely matching arm of a wider closed union.
            // Check the outer constraints as well, so this cannot discard authority or bounds.
            var outer=(ObjectNode)schema.deepCopy();outer.remove("oneOf");
            if(!new FileParseFlowPortSchema(outer).accepts(producer))return false;
            var sources=producer.schema.has("oneOf")?nonNullAlternatives(producer.schema):Set.of(producer.schema);
            for(var source:sources) {
                int matches=0;var provided=new FileParseFlowPortSchema(source);JsonNode matched=null;
                for(var choice:nonNullAlternatives(schema))if(new FileParseFlowPortSchema(choice).accepts(provided)) {matches++;matched=choice;}
                if(matches!=1)return false;
                // Full inclusion in one arm is insufficient: values in another arm would violate oneOf.
                for(var choice:nonNullAlternatives(schema))if(!choice.equals(matched)
                        && !provablyDisjointClosedObjects(provided,new FileParseFlowPortSchema(choice)))return false;
            }
            return !sources.isEmpty();
        }
        if(schema.has("const") && (!producer.schema.has("const") || !schema.path("const").equals(producer.schema.path("const"))))return false;
        if (schema.has("enum")) {
            if (!producer.schema.has("enum")) return false;
            for (JsonNode value : producer.schema.path("enum")) if (!contains(schema.path("enum"), value)) return false;
        }
        for (String bound : List.of("minimum", "exclusiveMinimum", "minItems", "minLength")) {
            if (schema.has(bound) && (!producer.schema.has(bound) || producer.schema.path(bound).decimalValue().compareTo(schema.path(bound).decimalValue()) < 0)) return false;
        }
        for (String bound : List.of("maximum", "exclusiveMaximum", "maxItems", "maxLength")) {
            if (schema.has(bound) && (!producer.schema.has(bound) || producer.schema.path(bound).decimalValue().compareTo(schema.path(bound).decimalValue()) > 0)) return false;
        }
        for (String exact : List.of("pattern", "format", "multipleOf")) {
            if (schema.has(exact) && !schema.path(exact).equals(producer.schema.path(exact))) return false;
        }
        if ("object".equals(type())) {
            var target = properties(); var source = producer.properties();
            if (!producer.required().containsAll(required())) return false;
            if (schema.path("additionalProperties").equals(io.saasforge.common.json.JsonContractSupport.strictMapper().booleanNode(false))
                    && (!producer.schema.path("additionalProperties").equals(io.saasforge.common.json.JsonContractSupport.strictMapper().booleanNode(false)) || !target.keySet().containsAll(source.keySet()))) return false;
            for (var entry : source.entrySet()) if (target.containsKey(entry.getKey()) && !target.get(entry.getKey()).accepts(entry.getValue())) return false;
        } else if ("array".equals(type()) && !items().accepts(producer.items())) return false;
        return true;
    }

    public FileParseFlowPortSchema asNullable() {
        if (nullable()) return this;
        var copy = (ObjectNode) schema(); copy.putArray("type").add(type()).add("null");
        if (copy.has("oneOf")) ((tools.jackson.databind.node.ArrayNode)copy.path("oneOf")).addObject().put("type","null");
        return new FileParseFlowPortSchema(copy);
    }

    public FileParseFlowPortSchema withoutLiterals() {
        var copy = (ObjectNode) schema();
        copy.remove("const");
        if ("object".equals(type())) {
            var properties = copy.putObject("properties");
            properties().forEach((key, value) -> properties.set(key, value.withoutLiterals().schema()));
        } else if ("array".equals(type())) copy.set("items", items().withoutLiterals().schema());
        return new FileParseFlowPortSchema(copy);
    }

    public static FileParseFlowPortSchema scalar(String type) {
        return new FileParseFlowPortSchema(JsonContractSupport.strictMapper().valueToTree(Map.of("type", type)));
    }

    public static FileParseFlowPortSchema boundedString(int minimum,int maximum,String pattern) {
        if(minimum<0 || maximum<minimum)throw new IllegalArgumentException("invalid string bounds");
        var schema=JsonContractSupport.strictMapper().createObjectNode().put("type","string").put("minLength",minimum).put("maxLength",maximum);
        if(pattern!=null)schema.put("pattern",pattern);return new FileParseFlowPortSchema(schema);
    }
    public static FileParseFlowPortSchema boundedInteger(long minimum,long maximum) {
        if(maximum<minimum)throw new IllegalArgumentException("invalid integer bounds");
        return new FileParseFlowPortSchema(JsonContractSupport.strictMapper().createObjectNode().put("type","integer").put("minimum",minimum).put("maximum",maximum));
    }

    public static FileParseFlowPortSchema object(Map<String, FileParseFlowPortSchema> properties, Set<String> required) {
        var fields = new LinkedHashMap<String, JsonNode>(); properties.forEach((key, value) -> fields.put(key, value.schema()));
        return new FileParseFlowPortSchema(JsonContractSupport.strictMapper().valueToTree(Map.of("type", "object", "properties", fields,
                "required", required.stream().sorted().toList(), "additionalProperties", false)));
    }

    public static FileParseFlowPortSchema array(FileParseFlowPortSchema items, int maximumItems, String port) {
        return new FileParseFlowPortSchema(JsonContractSupport.strictMapper().valueToTree(Map.of("type", "array", "items", items.schema(), "maxItems", maximumItems, "x-flow-port", port)));
    }

    public static FileParseFlowPortSchema constant(JsonNode value) {
        var mapper = JsonContractSupport.strictMapper();
        ObjectNode result = mapper.createObjectNode();
        if (value.isObject()) {
            var fields = new LinkedHashMap<String, FileParseFlowPortSchema>();
            for (var entry : value.properties()) fields.put(entry.getKey(), constant(entry.getValue()));
            result = (ObjectNode) object(fields, fields.keySet()).schema();
        } else if (value.isArray()) {
            FileParseFlowPortSchema items = value.isEmpty() ? scalar("null") : constant(value.get(0));
            var itemType = items.withoutLiterals();
            for (JsonNode item : value) {
                var candidate = constant(item).withoutLiterals();
                if (!itemType.accepts(candidate) || !candidate.accepts(itemType))
                    throw new IllegalArgumentException("heterogeneous constant array requires an explicitly supported union type");
            }
            // Constants retain their exact complete value; no fabricated trusted port annotation.
            result.put("type", "array"); result.set("items", items.schema()); result.put("maxItems", value.size()); result.put("minItems", value.size());
        } else {
            result.put("type", value.isNull() ? "null" : value.isBoolean() ? "boolean" : value.isNumber() ? (value.decimalValue().stripTrailingZeros().scale() <= 0 ? "integer" : "number") : "string");
        }
        result.set("const", FileParseFlowContracts.json(value, 262144));
        return new FileParseFlowPortSchema(result);
    }

    private static boolean contains(JsonNode array, JsonNode value) {
        for (JsonNode item : array) if (item.equals(value)) return true;
        return false;
    }

    private static void validateShape(JsonNode schema) {
        for (var entry : schema.properties()) if (!KEYWORDS.contains(entry.getKey())) throw new IllegalArgumentException("unsupported flow port schema keyword");
        if (schema.has("$schema") && !"https://json-schema.org/draft/2020-12/schema".equals(schema.path("$schema").asString()))
            throw new IllegalArgumentException("unsupported flow schema dialect");
        if (schema.has("x-flow-collect-outcomes") && !schema.path("x-flow-collect-outcomes").isBoolean())
            throw new IllegalArgumentException("outcome policy metadata must be boolean");
        String type = nonNullType(schema);
        if (!TYPES.contains(type)) throw new IllegalArgumentException("explicit flow port type required");
        if (schema.has("oneOf")) {
            var variants=schema.path("oneOf");
            if (!"object".equals(type) || !variants.isArray() || variants.size()<2 || variants.size()>5)
                throw new IllegalArgumentException("oneOf supports only bounded closed object identities");
            var unique=new java.util.HashSet<JsonNode>();
            for (var variant:variants) {
                validateShape(variant);
                if (!unique.add(variant) || variant.has("oneOf") || (!"object".equals(nonNullType(variant))
                        || !variant.path("additionalProperties").equals(io.saasforge.common.json.JsonContractSupport.strictMapper().booleanNode(false)))
                        && !(schema.path("type").isArray() && "null".equals(nonNullType(variant))))
                    throw new IllegalArgumentException("oneOf supports distinct closed object identities only");
            }
        }
        if (schema.has("x-flow-port") && (!schema.path("x-flow-port").isString() || !PORTS.contains(schema.path("x-flow-port").stringValue()))) throw new IllegalArgumentException("unknown flow provenance port");
        if ("array".equals(type)) {
            if (!schema.path("items").isObject()) throw new IllegalArgumentException("array requires an item schema");
            validateShape(schema.path("items"));
        } else if (schema.has("items")) throw new IllegalArgumentException("items requires an array");
        if ("object".equals(type)) {
            if (schema.has("properties") && !schema.path("properties").isObject()) throw new IllegalArgumentException("object properties must be declared");
            for (var entry : schema.path("properties").properties()) validateShape(entry.getValue());
            if (schema.has("required") && !schema.path("required").isArray()) throw new IllegalArgumentException("required must be an array");
            Set<String> required = new LinkedHashSet<>();
            for (var field : schema.path("required")) if (!field.isString() || !required.add(field.stringValue()) || !schema.path("properties").has(field.stringValue())) throw new IllegalArgumentException("required must name distinct declared properties");
            if (schema.has("additionalProperties") && !schema.path("additionalProperties").isBoolean()) throw new IllegalArgumentException("additionalProperties must be boolean");
        } else if (schema.has("properties") || schema.has("required") || schema.has("additionalProperties")) throw new IllegalArgumentException("object keywords require an object");
        for (String key : List.of("minItems", "maxItems", "minLength", "maxLength")) {
            if (schema.has(key) && (!schema.path(key).isIntegralNumber() || !schema.path(key).canConvertToInt() || schema.path(key).intValue() < 0)) throw new IllegalArgumentException("schema bound must be a nonnegative integer");
        }
    }

    /** A required property forbidden by the other closed object proves an empty intersection. */
    private static boolean provablyDisjointClosedObjects(FileParseFlowPortSchema left,FileParseFlowPortSchema right) {
        if(!"object".equals(left.type()) || !"object".equals(right.type()) || left.nullable() && right.nullable())return false;
        var closed=io.saasforge.common.json.JsonContractSupport.strictMapper().booleanNode(false);
        if(right.schema.path("additionalProperties").equals(closed) && !right.properties().keySet().containsAll(left.required()))return true;
        return left.schema.path("additionalProperties").equals(closed) && !left.properties().keySet().containsAll(right.required());
    }

    private static java.util.Set<JsonNode> nonNullAlternatives(JsonNode schema) {
        var result=new java.util.HashSet<JsonNode>();
        for (var variant:schema.path("oneOf")) if (!"null".equals(nonNullType(variant))) result.add(variant);
        return java.util.Set.copyOf(result);
    }

    private static String nonNullType(JsonNode schema) {
        JsonNode type = schema.path("type");
        if (type.isString()) return type.stringValue();
        if (type.isArray() && type.size() == 2) {
            String selected = null; boolean nullable = false;
            for (JsonNode item : type) {
                if (!item.isString()) throw new IllegalArgumentException("invalid nullable port type");
                if ("null".equals(item.stringValue())) nullable = true;
                else if (selected == null) selected = item.stringValue();
                else throw new IllegalArgumentException("only one non-null flow port type is allowed");
            }
            if (nullable && selected != null) return selected;
        }
        throw new IllegalArgumentException("explicit flow port type required");
    }

    public record Resolved(FileParseFlowPortSchema schema, boolean required) { }
}
