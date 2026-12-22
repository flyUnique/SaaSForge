package io.saasforge.fileparsing.core.toolflow.tool;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import tools.jackson.databind.JsonNode;

import java.util.Objects;
import java.util.Set;

public record FileParseToolDescriptor(String code, String version, String implementationDigest,
        Set<FileParseStageCode> allowedStages, Set<FileParseExecutionTarget> supportedTargets,
        JsonNode inputSchema, JsonNode parameterSchema, JsonNode outputSchema, EffectClass effectClass,
        ResourceLimits resourceLimits, Set<FileParseContentFailureReason> supportedContentFailures,
        ReplayContract replayContract, Set<FileParseDebugRecords.Mode> debugSupport,
        Set<FileParseArtifactRole> outputRoles, String provenanceContract, RetryContract retryContract, Set<PortGrant> portGrants) {
    public enum EffectClass { PURE, LOCAL_ARTIFACT, EXTERNAL_CALL, READ_ONLY_BUSINESS }
    public enum ReplayContract { PURE_RECOMPUTE, NATIVE_FACT_VERIFY }
    public enum PortGrant { ARTIFACT_READ, ARTIFACT_WRITE, PREPROCESS, OCR, AI, BUSINESS_READ, REMOTE_TOOL }
    public record RetryContract(Set<FileParseToolResult.FailureKind> retryableFailures, int maximumAttempts,
            boolean nativeQuerySupported, boolean nativeIdempotencySupported) {
        public RetryContract {
            retryableFailures = FileParseFlowContracts.orderedEnums(retryableFailures);
            if (maximumAttempts < 1 || maximumAttempts > 3 || retryableFailures.stream().anyMatch(kind -> kind != FileParseToolResult.FailureKind.TEMPORARY))
                throw new IllegalArgumentException("only declared known temporary failures may retry within the Tool budget");
        }
    }
    public FileParseToolDescriptor {
        code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version);
        implementationDigest = FileParseFlowContracts.digest(implementationDigest);
        allowedStages = Set.copyOf(Objects.requireNonNull(allowedStages)); supportedTargets = Set.copyOf(Objects.requireNonNull(supportedTargets));
        if (allowedStages.isEmpty() || supportedTargets.isEmpty()) throw new IllegalArgumentException("tool must declare actual stages and targets");
        inputSchema = FileParseFlowContracts.schema(inputSchema); parameterSchema = FileParseFlowContracts.schema(parameterSchema);
        outputSchema = FileParseFlowContracts.schema(outputSchema); Objects.requireNonNull(effectClass); Objects.requireNonNull(resourceLimits);
        Objects.requireNonNull(replayContract); supportedContentFailures = Set.copyOf(Objects.requireNonNull(supportedContentFailures));
        debugSupport = Set.copyOf(Objects.requireNonNull(debugSupport)); outputRoles = Set.copyOf(Objects.requireNonNull(outputRoles));
        provenanceContract = FileParseFlowContracts.text(provenanceContract, "provenance contract");
        Objects.requireNonNull(retryContract); portGrants = FileParseFlowContracts.orderedEnums(portGrants);
        if (effectClass == EffectClass.PURE && !portGrants.isEmpty()
                || effectClass == EffectClass.READ_ONLY_BUSINESS && !Set.of(PortGrant.BUSINESS_READ).containsAll(portGrants)
                || effectClass == EffectClass.LOCAL_ARTIFACT && portGrants.stream().anyMatch(grant -> Set.of(PortGrant.OCR,PortGrant.AI,PortGrant.BUSINESS_READ,PortGrant.REMOTE_TOOL).contains(grant))
                || effectClass == EffectClass.EXTERNAL_CALL && (!retryContract.nativeQuerySupported() || !retryContract.nativeIdempotencySupported()
                    || portGrants.stream().noneMatch(grant -> Set.of(PortGrant.OCR,PortGrant.AI,PortGrant.REMOTE_TOOL).contains(grant))))
            throw new IllegalArgumentException("Tool ports and native recovery contracts conflict with its effect class");
        if ((effectClass == EffectClass.PURE) != (replayContract == ReplayContract.PURE_RECOMPUTE)
                || effectClass == EffectClass.PURE && !supportedTargets.equals(Set.of(FileParseExecutionTarget.IN_PROCESS))
                || effectClass != EffectClass.PURE && allowedStages.stream().anyMatch(stage -> Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE).contains(stage))
                || !supportedContentFailures.isEmpty() && !allowedStages.equals(Set.of(FileParseStageCode.EXTRACT)))
            throw new IllegalArgumentException("tool effects conflict with its stage or replay contract");
    }
    @Override public JsonNode inputSchema() { return inputSchema.deepCopy(); }
    @Override public JsonNode parameterSchema() { return parameterSchema.deepCopy(); }
    @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
    public record ResourceLimits(int maximumInputBytes, int maximumOutputBytes, int maximumArtifactBytes,
            int maximumPixels, int timeoutSeconds) {
        public ResourceLimits {
            if (maximumInputBytes < 1 || maximumInputBytes > 20971520 || maximumOutputBytes < 1 || maximumOutputBytes > 262144
                    || maximumArtifactBytes < 1 || maximumArtifactBytes > 67108864 || maximumPixels < 1 || maximumPixels > 100000000
                    || timeoutSeconds < 1 || timeoutSeconds > 300) throw new IllegalArgumentException("tool resource limits exceed platform ceilings");
        }
        public static ResourceLimits defaults() { return new ResourceLimits(20971520, 262144, 67108864, 40000000, 300); }
    }
}
