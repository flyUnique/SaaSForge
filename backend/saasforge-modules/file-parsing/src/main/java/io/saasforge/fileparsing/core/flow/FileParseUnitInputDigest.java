package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/** One canonical source binding for routing and later verification. Source order is significant. */
public final class FileParseUnitInputDigest {
    private FileParseUnitInputDigest() { }
    public record Source(Long artifactId, String checksum) { }

    public static String compute(Long profileVersionId, String profileHash, String processor, String version,
            Map<String, Object> parameters, List<Source> sources, ObjectMapper mapper) {
        return CanonicalJson.sha256Hex(mapper.valueToTree(Map.of("profileVersionId", profileVersionId.toString(),
                "profileHash", profileHash, "processor", processor, "version", version, "parameters", parameters,
                "sources", sources.stream().map(source -> Map.of("artifactId", source.artifactId().toString(), "checksum", source.checksum())).toList())));
    }
}
