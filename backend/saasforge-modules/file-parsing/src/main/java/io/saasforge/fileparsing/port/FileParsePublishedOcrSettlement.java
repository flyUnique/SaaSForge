package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;

import java.util.List;
import java.util.Optional;

/** A verified published OCR output may settle its original native result without dispatch authorization. */
public interface FileParsePublishedOcrSettlement {
    /** Recognizes a previously returned native effect without consulting current provider authority. */
    default boolean hasOriginal(Formal output) { return false; }
    default Optional<Returned> findReturned(FormalSource source) { return Optional.empty(); }
    default void settle(Formal output) { }
    default void settle(Debug output) { }

    record Formal(FileParseStorageProof execution, FileParseStageCode stageCode, Long sourceArtifactId,
            Long outputArtifactId, String provider, String profileDigest, String operation) {
        public FormalSource source() {
            return new FormalSource(execution, stageCode, sourceArtifactId, provider, profileDigest, operation);
        }
    }

    record FormalSource(FileParseStorageProof execution, FileParseStageCode stageCode, Long sourceArtifactId,
            String provider, String profileDigest, String operation) { }

    /** A known native result either still staged or published under its original resource call identity. */
    record Returned(String callIdentity, FileParseArtifact artifact) { }

    record Debug(FileParseDebugExecution execution, CallSelection selection, List<Long> exactInputIds,
            FileParseDebugTechnicalFile output, Route route, String operation) {
        public Debug { exactInputIds = List.copyOf(exactInputIds); }
    }

    static FileParsePublishedOcrSettlement none() { return new FileParsePublishedOcrSettlement() { }; }
}
