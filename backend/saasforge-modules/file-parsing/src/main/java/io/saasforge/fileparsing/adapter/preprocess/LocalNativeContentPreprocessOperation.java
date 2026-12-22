package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import java.util.Map;

/** Validates native content while retaining the exact authorized source bytes and MIME type. */
public final class LocalNativeContentPreprocessOperation implements FileParsePreprocessOperation {
    public static FileParsePreprocessIdentity descriptor() {
        return new FileParsePreprocessIdentity("local.native-content", "1",
                FileParseImplementationDigests.of(LocalNativeContentPreprocessOperation.class, FileParseNativeContent.class));
    }

    @Override
    public FileParsePreprocessIdentity identity() {
        return descriptor();
    }

    @Override
    public Output execute(Input input, Map<String, Object> parameters) {
        PreprocessParameters.keys(parameters);
        var candidate = FileParseNativeContent.candidate(input.contentType(), input.bytes());
        return new Output(input.bytes(), input.contentType(), null,
                Map.of("nativeContentType", input.contentType(), "textLength", candidate.path("text").asString().length(),
                        "groupable", true));
    }
}
