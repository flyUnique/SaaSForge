package io.saasforge.fileparsing.core.tooldebug;

import java.net.URI;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Standalone schemas never load external documents. Reference-like ordinary data is left untouched. */
public final class ToolDebugSchema {
    private static final Set<String> SINGLE=Set.of("additionalProperties","unevaluatedProperties","unevaluatedItems","propertyNames","contains","items","not","if","then","else","additionalItems","contentSchema");
    private static final Set<String> ARRAYS=Set.of("allOf","anyOf","oneOf","prefixItems");
    private static final Set<String> MAPS=Set.of("properties","patternProperties","dependentSchemas","$defs","definitions");
    private ToolDebugSchema() { }
    public static void requireLocal(JsonNode schema) {
        ToolDebugJson.canonicalBytes(schema,262144);var nodes=new IdentityHashMap<JsonNode,List<JsonNode>>();var anchors=new LinkedHashMap<String,JsonNode>();
        collect(schema,nodes,anchors,0);var references=new IdentityHashMap<JsonNode,List<JsonNode>>();
        for(var node:nodes.keySet()) {
            var targets=new ArrayList<JsonNode>();
            for(String keyword:List.of("$ref","$dynamicRef","$recursiveRef"))if(node.has(keyword)) {
                var ref=node.path(keyword);if(!ref.isTextual() || !ref.asString().startsWith("#"))throw rejected();
                String pointer;try {pointer=URI.create(ref.asString()).getFragment();}catch(IllegalArgumentException invalid){throw rejected();}
                var target=pointer.isEmpty()?schema:pointer.startsWith("/")?schema.at(pointer):anchors.get(pointer);
                if(target==null || !nodes.containsKey(target))throw rejected();targets.add(target);
            }
            references.put(node,targets);
        }
        var complete=new IdentityHashMap<JsonNode,Integer>();var active=new IdentityHashMap<JsonNode,Boolean>();
        visit(schema,nodes,references,active,complete,0);
    }
    private static void collect(JsonNode schema,IdentityHashMap<JsonNode,List<JsonNode>> nodes,Map<String,JsonNode> anchors,int depth) {
        if(depth>64 || nodes.size()>5000 || !schema.isObject()&&!schema.isBoolean())throw rejected();
        if(nodes.containsKey(schema))return;var children=new ArrayList<JsonNode>();nodes.put(schema,children);
        if(schema.has("$id") || schema.has("$vocabulary"))throw rejected();
        if(schema.has("$schema") && !"https://json-schema.org/draft/2020-12/schema".equals(schema.path("$schema").asString()))throw rejected();
        for(String keyword:List.of("$anchor","$dynamicAnchor"))if(schema.has(keyword)) {
            var name=schema.path(keyword);if(!name.isTextual()||!name.asString().matches("[A-Za-z][A-Za-z0-9._:-]{0,127}")||anchors.putIfAbsent(name.asString(),schema)!=null)throw rejected();
        }
        for(String keyword:SINGLE)if(schema.has(keyword))children.add(schema.path(keyword));
        for(String keyword:ARRAYS)if(schema.has(keyword)) {
            if(!schema.path(keyword).isArray())throw rejected();schema.path(keyword).forEach(children::add);
        }
        for(String keyword:MAPS)if(schema.has(keyword)) {
            if(!schema.path(keyword).isObject())throw rejected();schema.path(keyword).properties().forEach(entry->children.add(entry.getValue()));
        }
        for(var child:children)collect(child,nodes,anchors,depth+1);
    }
    private static int visit(JsonNode node,IdentityHashMap<JsonNode,List<JsonNode>> nodes,IdentityHashMap<JsonNode,List<JsonNode>> references,
            IdentityHashMap<JsonNode,Boolean> active,IdentityHashMap<JsonNode,Integer> complete,int depth) {
        if(depth>64)throw rejected();
        var suffix=complete.get(node);if(suffix!=null){if(depth+suffix>64)throw rejected();return suffix;}
        if(active.put(node,true)!=null)throw rejected();int maximum=0;
        for(var child:nodes.get(node))maximum=Math.max(maximum,1+visit(child,nodes,references,active,complete,depth+1));
        for(var ref:references.get(node))maximum=Math.max(maximum,1+visit(ref,nodes,references,active,complete,depth+1));
        if(maximum>64)throw rejected();active.remove(node);complete.put(node,maximum);return maximum;
    }
    private static IllegalArgumentException rejected(){return new IllegalArgumentException("TOOL_DEBUG_SCHEMA_REFERENCE_INVALID");}
}
