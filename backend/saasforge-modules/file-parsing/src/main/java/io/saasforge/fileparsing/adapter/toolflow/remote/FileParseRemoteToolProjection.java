package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Pure server projection used at both acceptance and independent proof; it never calls the native supplier or File. */
public final class FileParseRemoteToolProjection {
    private FileParseRemoteToolProjection() { }
    public static FileParseToolResult project(FileParseRemoteTool tool, FileParseToolInput input, FileParseToolCompletion original, Map<String,AcceptedArtifactRef> published) {
        var result=Objects.requireNonNull(tool.project(input,original,Map.copyOf(published)));
        require(new HashSet<>(result.createdArtifactIds()).equals(published.values().stream().map(AcceptedArtifactRef::artifactId).collect(Collectors.toSet()))
                && result.createdArtifactIds().size()==published.size());
        var failure=original.result().failure();
        if(failure!=null) {
            require(failure.kind()!=FileParseToolResult.FailureKind.UNKNOWN && result.failure()!=null && result.failure().kind()==failure.kind()
                    && result.failure().code().equals(failure.code()) && result.failure().contentReasons().equals(failure.contentReasons()));
            require(published.keySet().containsAll(failure.evidenceSlots()));
            require(new HashSet<>(result.failure().evidenceArtifactIds()).equals(failure.evidenceSlots().stream().map(slot->published.get(slot).artifactId()).collect(Collectors.toSet())));
        }
        return result;
    }
    public static void verify(FileParseRemoteTool tool, FileParseToolInput input, FileParseToolCompletion original,
            Map<String,AcceptedArtifactRef> published, FileParseToolResult accepted) {
        require(digest(project(tool,input,original,published)).equals(digest(accepted)));
    }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if(!valid)throw new IllegalArgumentException("FLOW_REMOTE_PROJECTION_NOT_PROVEN"); }
}
