package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Only bounded textual inputs have sufficient submission-time work facts. Unknown pixels/pages remain HEAVY. */
public enum FileParseWorkload {
    LIGHT, HEAVY;
    private static final long MAX_THRESHOLD = 2 * 1024 * 1024;
    private static final Set<String> TEXT_TYPES = Set.of("text/plain", "text/csv", "application/json", "application/csv");
    public static Map<String, Object> metadata(List<FileParseInputItem> inputs, long threshold) {
        requireThreshold(threshold);
        if (inputs.size() == 1 && TEXT_TYPES.contains(inputs.getFirst().contentType())
                && inputs.getFirst().sizeBytes() > 0 && inputs.getFirst().sizeBytes() <= threshold) {
            return lightMetadata(inputs.getFirst().sizeBytes(), threshold);
        }
        return Map.of("workloadClass", HEAVY.name(), "workloadPolicyDigest", policy(threshold),
                "workloadThresholdBytes", threshold, "workloadBasis", "UNKNOWN_OR_DOCUMENT");
    }
    static Map<String, Object> lightMetadata(long bytes) { return lightMetadata(bytes, 256 * 1024); }
    private static Map<String, Object> lightMetadata(long bytes, long threshold) {
        return Map.of("workloadClass", LIGHT.name(), "workloadPolicyDigest", policy(threshold),
                "workloadBasis", "SINGLE_SMALL_TEXT", "workloadBytes", bytes, "workloadThresholdBytes", threshold);
    }
    private static void requireThreshold(long threshold) {
        if (threshold < 1 || threshold > MAX_THRESHOLD) throw new IllegalArgumentException("light threshold out of range");
    }
    private static String policy(long threshold) { return Sha256Digests.framed("file-parse-workload-v1", "single-small-text", Long.toString(threshold)); }
    public static FileParseWorkload from(Map<String, Object> payload) {
        Object bytes = payload.get("workloadBytes"), value = payload.get("workloadThresholdBytes");
        if (!(value instanceof Number threshold) || threshold.longValue() < 1 || threshold.longValue() > MAX_THRESHOLD) return HEAVY;
        return policy(threshold.longValue()).equals(payload.get("workloadPolicyDigest"))
                && "SINGLE_SMALL_TEXT".equals(payload.get("workloadBasis")) && LIGHT.name().equals(payload.get("workloadClass"))
                && bytes instanceof Number number && number.longValue() > 0 && number.longValue() <= threshold.longValue() ? LIGHT : HEAVY;
    }
}
