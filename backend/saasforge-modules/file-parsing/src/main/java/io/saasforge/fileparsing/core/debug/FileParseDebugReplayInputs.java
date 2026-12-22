package io.saasforge.fileparsing.core.debug;

import java.util.List;

/** A retained input includes transitive ancestors; page coverage is measured against the actual frozen ROOT. */
public final class FileParseDebugReplayInputs {
    private FileParseDebugReplayInputs() { }
    public static boolean coversSinglePage(FileParseDebugTechnicalPlan.Root root,FileParseDebugTechnicalPlan.Input input,Long sourceArtifactId) {
        return input.producerUnitId()!=null && input.sourceArtifactIds().contains(sourceArtifactId)
                && input.sourceArtifactIds().stream().filter(root.pageArtifactIds()::contains).toList().equals(List.of(sourceArtifactId));
    }
}
