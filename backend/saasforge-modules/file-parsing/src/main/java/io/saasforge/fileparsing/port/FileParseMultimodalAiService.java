package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;

public interface FileParseMultimodalAiService {

    FileParseMultimodalAiResult execute(ExecuteFileParseMultimodalAiCommand command);

    default boolean acceptsFormalOutput(FileParseStorageProof proof) { return false; }

    default FileParseMultimodalAiResult executeFormal(ExecuteFileParseMultimodalAiCommand command, FormalFileParseAiSource source) {
        throw new IllegalStateException("Formal AI output authority is unavailable");
    }
}
