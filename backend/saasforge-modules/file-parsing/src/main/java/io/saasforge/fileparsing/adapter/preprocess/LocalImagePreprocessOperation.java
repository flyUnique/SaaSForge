package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

public final class LocalImagePreprocessOperation implements FileParsePreprocessOperation {
    private final FileParseImageNormalizer normalizer;
    public LocalImagePreprocessOperation(FileParseImageNormalizer normalizer) { this.normalizer = normalizer; }
    public static FileParsePreprocessIdentity descriptor() {
        return new FileParsePreprocessIdentity("local.image-normalize", "1", FileParseImplementationDigests.of(
                LocalImagePreprocessOperation.class, FileParseImageNormalizer.class, PreprocessParameters.class, io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.class));
    }
    @Override public FileParsePreprocessIdentity identity() { return descriptor(); }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        PreprocessParameters.keys(parameters, "maxWidth", "maxHeight", "maxPixels", "maxSourcePixels", "maxOutputBytes", "enhancement");
        var policy = new FileParseImageNormalizer.Policy((int) PreprocessParameters.number(parameters, "maxWidth", 8192, 16384),
                (int) PreprocessParameters.number(parameters, "maxHeight", 8192, 16384),
                PreprocessParameters.number(parameters, "maxPixels", 40000000, 40000000),
                PreprocessParameters.number(parameters, "maxSourcePixels", 40000000, 100000000),
                PreprocessParameters.number(parameters, "maxOutputBytes", 64 * 1024 * 1024, 64 * 1024 * 1024));
        @SuppressWarnings("unchecked") Map<String, Object> enhancement = (Map<String, Object>) parameters.getOrDefault("enhancement", Map.of());
        var result = normalizer.normalize(input.bytes(), policy, enhancement);
        return new Output(result.bytes(), result.contentType(), result.geometry(), Map.of("imageQuality", normalizer.quality(result.bytes())));
    }
}
