package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Pure collection provenance shared by live preparation, historical proof and the collector algorithm. */
public final class FileParseFlowCollectionProofs {
    public static final String CODE = "candidate.collect-pages";
    public static final String VERSION = "1";
    public static final String PROVENANCE = "frozen-manifest-collection/v1";
    private FileParseFlowCollectionProofs() { }
    public static void requireQualified(FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts, JsonNode collection) {
        String digest = CanonicalJson.sha256Hex(collection); boolean matched = false;
        for (var fact : facts.nodes().values()) {
            var node = fact.node();
            if (node.kind() != FileParseFlowNodeDefinition.Kind.FOREACH || node.state() != FileParseFlowNodeState.SUCCEEDED
                    || fact.output() == null || !digest.equals(CanonicalJson.sha256Hex(fact.output().json()))) continue;
            var manifest = facts.manifests().get(node.instanceKey()); require(manifest != null && !manifest.isEmpty());
            for (var item : manifest) require(item.scope().equals(node.scope()) && item.flowRunId().equals(node.flowRunId()) && item.foreachNodeId().equals(node.id()));
            requireCompleteManifest(manifest, collection); matched = true;
        }
        require(matched);
    }
    public static void requireCompleteManifest(List<FileParseFlowRuntimeRecords.ManifestItem> supplied, JsonNode collection) {
        var manifest = List.copyOf(supplied); var rows = ordered(collection); require(!manifest.isEmpty() && manifest.size() == rows.size());
        var first = manifest.getFirst(); var keys = new HashSet<String>(); JsonNode target = null;
        for (int index = 0; index < manifest.size(); index++) {
            var item = manifest.get(index); var row = rows.get(index);
            require(item.scope().equals(first.scope()) && item.flowRunId().equals(first.flowRunId()) && item.foreachNodeId().equals(first.foreachNodeId())
                    && item.stableOrder() == index && keys.add(item.itemKey()) && item.itemKey().equals(row.path("itemKey").asString())
                    && item.collectionDigest().equals(collection.path("collectionDigest").asString()) && item.inputPayload() != null
                    && Set.of(FileParseFlowRuntimeRecords.SourceKind.ARTIFACT, FileParseFlowRuntimeRecords.SourceKind.DEBUG_SOURCE,
                        FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE).contains(item.sourceKind()));
            var expected = item.inputPayload().json(); if (expected.has("page")) expected = expected.path("page"); var actual = row.path("value").path("page");
            require(CanonicalJson.sha256Hex(expected).equals(CanonicalJson.sha256Hex(actual))
                    && item.sourceId().equals(referenceId(actual.path("source"),item.sourceKind()==FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE?"debugTechnicalFileId":"artifactId"))
                    && item.sourceDigest().equals(actual.path("source").path("checksumSha256").asString()));
            if(item.sourceKind()==FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE)originalSourceAnchor(actual);
            require(target == null || CanonicalJson.sha256Hex(target).equals(CanonicalJson.sha256Hex(actual.path("target")))); target = actual.path("target");
        }
    }
    /** Original retained source attribution remains separate from a derived Debug File's manifest identity. */
    public static JsonNode originalSourceAnchor(JsonNode page) {
        var source=page.path("source");
        if(source.has("artifactId")) {
            referenceId(source,"artifactId");
            require(!page.has("sourceAnchor") || source.equals(page.path("sourceAnchor")));
            return source.deepCopy();
        }
        referenceId(source,"debugTechnicalFileId");
        var anchor=page.path("sourceAnchor");referenceId(anchor,"artifactId");return anchor.deepCopy();
    }
    private static Long referenceId(JsonNode reference,String idField) {
        require(reference.isObject() && reference.size()==2 && reference.path(idField).isString() && reference.path("checksumSha256").isString());
        io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(reference.path("checksumSha256").asString());
        return io.saasforge.common.id.InternalIdStrings.requirePositive(reference.path(idField).asString());
    }
    /** The Tool's registered input Schema supplies complete page/projection validation; these are collection identity checks. */
    public static List<JsonNode> ordered(JsonNode collection) {
        require(collection.isObject() && collection.path("items").isArray() && !collection.path("items").isEmpty() && collection.path("items").size() <= 10000);
        var rows = new ArrayList<JsonNode>(); collection.path("items").forEach(row -> rows.add(row.deepCopy()));
        for (var row : rows) require(row.path("order").isIntegralNumber() && row.path("order").bigIntegerValue().signum() >= 0
                && row.path("order").bigIntegerValue().compareTo(BigInteger.valueOf(9999)) <= 0);
        rows.sort(Comparator.comparingInt(row -> row.path("order").intValue())); var keys = new HashSet<String>();
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index); var page = row.path("value").path("page");
            require("SUCCEEDED".equals(row.path("outcome").asString()) && row.path("order").intValue() == index && row.path("itemKey").isString()
                    && keys.add(row.path("itemKey").asString()) && row.path("itemKey").asString().equals(page.path("itemKey").asString())
                    && page.path("order").isIntegralNumber() && row.path("order").bigIntegerValue().equals(page.path("order").bigIntegerValue()));
        }
        return List.copyOf(rows);
    }
    private static void require(boolean condition) { if (!condition) throw new IllegalArgumentException("FLOW_COLLECTION_NATIVE_MANIFEST_OR_OUTPUT_INVALID"); }
}
