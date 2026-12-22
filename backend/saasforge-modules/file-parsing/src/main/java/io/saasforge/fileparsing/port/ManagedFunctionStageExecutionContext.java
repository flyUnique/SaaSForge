package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ManagedFunctionStageExecutionContext(
        FileParseProcessorContext processorContext,
        Long jobId,
        int jobAttempt,
        int stageOrder,
        int stageAttempt,
        String processorCode,
        String processorVersion,
        String inputDigest,
        Map<String, Object> safeParameters,
        Set<FileParseArtifactRole> outputArtifactRoles
) {

    public ManagedFunctionStageExecutionContext(
            FileParseProcessorContext processorContext,
            Long jobId,
            int jobAttempt,
            int stageOrder,
            int stageAttempt,
            String processorCode,
            String processorVersion,
            String inputDigest,
            Map<String, Object> safeParameters
    ) {
        this(
                processorContext,
                jobId,
                jobAttempt,
                stageOrder,
                stageAttempt,
                processorCode,
                processorVersion,
                inputDigest,
                safeParameters,
                Set.of()
        );
    }

    public ManagedFunctionStageExecutionContext {
        Objects.requireNonNull(processorContext, "processorContext must not be null");
        if (jobId == null || jobId < 1L) {
            throw new IllegalArgumentException("jobId must be positive");
        }
        if (jobAttempt < 1) {
            throw new IllegalArgumentException("jobAttempt must be positive");
        }
        if (stageOrder < 1) {
            throw new IllegalArgumentException("stageOrder must be positive");
        }
        if (stageAttempt < 1) {
            throw new IllegalArgumentException("stageAttempt must be positive");
        }
        processorCode = requireText(processorCode, "processorCode");
        processorVersion = requireText(processorVersion, "processorVersion");
        inputDigest = requireText(inputDigest, "inputDigest");
        safeParameters = safeParameters == null ? Map.of() : Map.copyOf(safeParameters);
        outputArtifactRoles = outputArtifactRoles == null ? Set.of() : Set.copyOf(outputArtifactRoles);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
