package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import tools.jackson.databind.JsonNode;
import java.util.List;

/** Immutable manifest references; raw payloads are read one at a time through the source service. */
public record FileParseVerifiedDebugSource(FileParseDebugRecords.Scope scope, FileParseDebugSourceSelection selection,
        FileParseDebugRecords.Mode mode, String completeness, String retentionImpact,
        List<FileParseArtifact> artifacts, List<FileParseDebugTarget> sourceProfiles, List<Root> roots, List<Preprocess> preprocess, List<Media> media,
        List<FileParseDebugRecords.Dependency> pinDependencies, JsonNode canonicalManifest, String sourceDigest) {
    public FileParseVerifiedDebugSource {
        java.util.Objects.requireNonNull(scope); java.util.Objects.requireNonNull(selection); java.util.Objects.requireNonNull(mode);
        roots = List.copyOf(roots); preprocess = List.copyOf(preprocess); media = List.copyOf(media);
        artifacts = List.copyOf(artifacts); sourceProfiles = List.copyOf(sourceProfiles); pinDependencies = List.copyOf(pinDependencies);
        canonicalManifest = canonicalManifest.deepCopy();
        var json = new tools.jackson.databind.json.JsonMapper();
        if (!same(json.valueToTree(roots),canonicalManifest.path("roots")) || !same(json.valueToTree(preprocess),canonicalManifest.path("preprocess"))
                || !same(json.valueToTree(media),canonicalManifest.path("media")) || !same(json.valueToTree(selection),canonicalManifest.path("selection"))
                || !same(json.valueToTree(pinDependencies),canonicalManifest.path("dependencies"))) throw new IllegalArgumentException("source manifest references mismatch");
        if (!CanonicalJson.sha256Hex(canonicalManifest).equals(sourceDigest)) throw new IllegalArgumentException("source manifest digest mismatch");
    }
    private static boolean same(JsonNode left,JsonNode right) {
        return CanonicalJson.toCanonicalString(left).equals(CanonicalJson.toCanonicalString(right));
    }
    public record Media(Long artifactId, String checksumSha256, String contentType, Integer width, Integer height, Integer frames) { }
    public record Root(FileParseDebugSourceSelection.Root selection, Long unitId,
            io.saasforge.fileparsing.core.flow.FileParseUnitPlan plan, long generation, int attempt, List<ReplayInput> replayInputs) {
        public Root { replayInputs = List.copyOf(replayInputs); }
    }
    public record ReplayInput(Long artifactId, Long producerUnitId, List<Long> sourceArtifactIds,
            io.saasforge.fileparsing.core.flow.FileParseUnitPlan producerPlan) {
        public ReplayInput(Long artifactId, Long producerUnitId, List<Long> sourceArtifactIds) {
            this(artifactId,producerUnitId,sourceArtifactIds,null);
        }
        public ReplayInput { sourceArtifactIds = List.copyOf(sourceArtifactIds); }
    }
    public record Preprocess(Long unitId, Long outputId, Long artifactId, Long sourceArtifactId,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan plan,
            io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry) { }
    @Override public JsonNode canonicalManifest() { return canonicalManifest.deepCopy(); }
}
