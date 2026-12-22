package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** Exact implementation and bounded parameter contract. Digests are lowercase SHA-256. */
public record FileParseProjectionDescriptor(String code, String exactVersion, String implementationDigest,
        FileParseStageCode stage, JsonNode parameterSchema, Limits limits) {
    public FileParseProjectionDescriptor {
        if (code == null || !code.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
                || exactVersion == null || !exactVersion.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
                || implementationDigest == null || !implementationDigest.matches("[a-f0-9]{64}")
                || !Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE).contains(stage)
                || parameterSchema == null || !parameterSchema.isObject() || limits == null)
            throw new IllegalArgumentException("pure transform requires an exact descriptor and limits");
        QualityJsonBounds.requireBounded(parameterSchema, 24, 10000, 65536);
        parameterSchema = parameterSchema.deepCopy();
    }
    @Override public JsonNode parameterSchema() { return parameterSchema.deepCopy(); }

    public record Limits(int maximumBytes, int maximumDepth, int maximumNodes, int maximumTraces, int maximumProblems) {
        public static final Limits DEFAULT = new Limits(20 * 1024 * 1024, 64, 200000, 10000, 10000);
        public Limits {
            if (maximumBytes < 1 || maximumBytes > 20 * 1024 * 1024 || maximumDepth < 1 || maximumDepth > 64
                    || maximumNodes < 1 || maximumNodes > 200000 || maximumTraces < 1 || maximumTraces > 10000
                    || maximumProblems < 1 || maximumProblems > 10000)
                throw new IllegalArgumentException("transform limits must be within platform budgets");
        }
    }
}
