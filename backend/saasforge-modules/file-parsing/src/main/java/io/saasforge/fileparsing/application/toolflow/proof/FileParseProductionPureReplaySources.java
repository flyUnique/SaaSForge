package io.saasforge.fileparsing.application.toolflow.proof;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplaySources;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Metadata-only quality expansion anchored to the already verified original ROOT/REPAIR projection. */
public final class FileParseProductionPureReplaySources implements FileParseFlowPureReplaySources {
    private final FileParseArtifactRepository artifacts;
    private final FileParseGroupRepository groups;
    private final ObjectMapper json;
    public FileParseProductionPureReplaySources(FileParseArtifactRepository artifacts, FileParseGroupRepository groups, ObjectMapper json) {
        this.artifacts = Objects.requireNonNull(artifacts); this.groups = Objects.requireNonNull(groups); this.json = Objects.requireNonNull(json);
    }
    @Override public List<Item> resolve(VerifiedQualitySelection selection, JsonNode source) {
        require(selection.owner() instanceof FileParseFlowOwner.StageOwner && source.isArray() && source.size() <= 10000);
        var owner = (FileParseFlowOwner.StageOwner) selection.owner(); var scope = owner.scope();
        var anchor = selection.input().path("projection").path("source");
        Long groupId = id(anchor.path("groupId"));
        require(anchor.path("artifacts").isArray() && anchor.path("artifacts").size() <= 10000);
        var allowed = new LinkedHashMap<Long, String>();
        for (var ref : anchor.path("artifacts")) {
            Long artifactId = id(ref.path("artifactId")); String digest = ref.path("checksumSha256").asString();
            require(digest != null && digest.matches("[a-f0-9]{64}") && allowed.putIfAbsent(artifactId, digest) == null);
        }
        var actualArtifacts = new HashMap<Long, FileParseArtifact>();
        var actualGroups = new HashMap<Long, FileParseGroup>();
        var result = new ArrayList<Item>(); var keys = new HashSet<String>();
        for (int order = 0; order < source.size(); order++) {
            var value = source.get(order); require(value.isObject());
            var frame = value.has("projection") ? value.path("projection") : value;
            FileParseFlowRuntimeRecords.SourceKind kind; Long sourceId; String digest; String key;
            if (frame.path("source").has("groupId")) {
                require(groupId.equals(id(frame.at("/source/groupId"))) && same(anchor, frame.path("source")));
                var group = actualGroups.computeIfAbsent(groupId, ignored -> groups.findById(scope.tenantId(), scope.sourceAppId(), owner.requestId(), groupId).orElseThrow(FileParseProductionPureReplaySources::invalid));
                require(groupId.equals(group.groupId()) && scope.tenantId().equals(group.tenantId()) && scope.sourceAppId().equals(group.sourceAppId())
                        && owner.requestId().equals(group.requestId()) && group.state() == FileParseGroupState.CONFIRMED);
                kind = FileParseFlowRuntimeRecords.SourceKind.GROUP; sourceId = groupId;
                digest = CanonicalJson.sha256Hex(json.valueToTree(group)); key = "group:" + groupId;
            } else {
                var ref = value.has("artifactId") ? value : value.path("source");
                require(ref.isObject() && ref.size() == 2);
                sourceId = id(ref.path("artifactId")); digest = ref.path("checksumSha256").asString();
                require(allowed.containsKey(sourceId) && allowed.get(sourceId).equals(digest));
                var artifact = actualArtifacts.computeIfAbsent(sourceId, current -> artifacts.findById(scope.tenantId(), scope.sourceAppId(), owner.requestId(), current).orElseThrow(FileParseProductionPureReplaySources::invalid));
                require(sourceId.equals(artifact.artifactId()) && scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId())
                        && owner.requestId().equals(artifact.requestId()) && digest.equals(artifact.checksumSha256()));
                kind = FileParseFlowRuntimeRecords.SourceKind.ARTIFACT; key = "artifact:" + sourceId;
                if (value.has("pageIndex")) {
                    var page = value.path("pageIndex");
                    require(page.isIntegralNumber() && page.canConvertToInt() && page.intValue() >= 0 && page.intValue() < 10000
                            && artifact.pageIndex() != null && artifact.pageIndex() == page.intValue());
                    key += "/page:" + page.intValue();
                }
                if (value.has("sourceAnchor")) require(same(value.path("sourceAnchor"), ref));
                require(!value.has("target"));
            }
            if (value.has("itemKey")) { require(value.path("itemKey").isString()); key = value.path("itemKey").asString(); }
            require(key != null && !key.isBlank() && key.length() <= 256 && keys.add(key)
                    && (!value.has("order") || value.path("order").isIntegralNumber() && value.path("order").intValue() == order));
            result.add(new Item(key, order, kind, sourceId, digest, value));
        }
        return List.copyOf(result);
    }
    private static Long id(JsonNode value) { require(value.isString()); return LongValueContract.positiveString(value.asString(), "pure replay source"); }
    private static boolean same(JsonNode left, JsonNode right) { return CanonicalJson.sha256Hex(left).equals(CanonicalJson.sha256Hex(right)); }
    private static void require(boolean valid) { if (!valid) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_PURE_REPLAY_SOURCE_INVALID"); }
}
