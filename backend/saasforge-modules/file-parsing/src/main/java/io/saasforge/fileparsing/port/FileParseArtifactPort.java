package io.saasforge.fileparsing.port;

import java.util.function.Consumer;

public interface FileParseArtifactPort {

    ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command);

    FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command);

    StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command);

    default boolean supportsFormalAiOutput() { return false; }

    default StoredFileParseArtifact storeFormalAiOutput(StoreFileParseArtifactCommand command,
            Consumer<StoredFileParseArtifact> publish) {
        throw new IllegalStateException("Formal AI output authority is unavailable");
    }
}
