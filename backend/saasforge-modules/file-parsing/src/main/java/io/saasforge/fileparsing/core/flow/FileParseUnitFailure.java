package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/** One failure write contract: ordinary errors have no content witness. */
public record FileParseUnitFailure(String errorCode, boolean retryable, FileParseContentFailureEvidence evidence, String digest) {
    public FileParseUnitFailure {
        if (errorCode == null || !errorCode.matches("[A-Z][A-Z0-9_]{1,159}")
                || (evidence == null) != (digest == null) || evidence != null && (retryable || !digest.matches("[0-9a-f]{64}")))
            throw new IllegalArgumentException("unit failure requires a safe code and a consistent terminal content witness");
    }
    public static FileParseUnitFailure standard(String code, boolean retryable) { return new FileParseUnitFailure(code, retryable, null, null); }
    public static FileParseUnitFailure content(String code, FileParseContentFailureEvidence evidence, ObjectMapper mapper) {
        evidence.requireBounded(mapper);
        return new FileParseUnitFailure(code, false, evidence, checksum(code, evidence, mapper));
    }
    public void verifyDigest(ObjectMapper mapper) {
        if (evidence == null) return;
        evidence.requireBounded(mapper);
        if (!digest.equals(checksum(errorCode, evidence, mapper))) throw new IllegalArgumentException("unit content failure digest changed");
    }
    private static String checksum(String code, FileParseContentFailureEvidence evidence, ObjectMapper mapper) {
        return CanonicalJson.sha256Hex(mapper.valueToTree(Map.of("errorCode", code, "evidence", evidence)));
    }
}
