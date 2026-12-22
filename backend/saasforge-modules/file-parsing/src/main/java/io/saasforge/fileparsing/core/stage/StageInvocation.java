package io.saasforge.fileparsing.core.stage;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record StageInvocation(
        String protocolVersion,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long asyncJobId,
        int jobAttempt,
        FileParseStageCode stageCode,
        int stageOrder,
        int stageAttempt,
        String invocationCode,
        String processorCode,
        String processorVersion,
        String inputDigest,
        Instant issuedAt,
        Instant deadlineAt,
        FileParseResourceProfile resourceProfile,
        Map<String, Object> safeParameters,
        List<StageInputArtifactRef> inputArtifacts,
        List<FileParseOutputUpload> outputUploads,
        Map<String, Object> writeback
) {

    public StageInvocation {
        protocolVersion = FileParseStageContractValidation.requireText(protocolVersion, "protocolVersion");
        if (!FileParseStageContractValidation.CONTRACT_VERSION.equals(protocolVersion)) {
            throw new IllegalArgumentException("unsupported protocolVersion");
        }
        FileParseStageContractValidation.requireId(tenantId, "tenantId");
        FileParseStageContractValidation.requireId(sourceAppId, "sourceAppId");
        FileParseStageContractValidation.requireId(requestId, "requestId");
        FileParseStageContractValidation.requireId(asyncJobId, "asyncJobId");
        FileParseStageContractValidation.requirePositiveInt(jobAttempt, "jobAttempt");
        if (stageCode == null) {
            throw new IllegalArgumentException("stageCode must not be null");
        }
        FileParseStageContractValidation.requirePositiveInt(stageOrder, "stageOrder");
        FileParseStageContractValidation.requirePositiveInt(stageAttempt, "stageAttempt");
        FileParseStageContractValidation.requireText(invocationCode, "invocationCode");
        FileParseStageContractValidation.requireText(processorCode, "processorCode");
        FileParseStageContractValidation.requireText(processorVersion, "processorVersion");
        FileParseStageContractValidation.requireText(inputDigest, "inputDigest");
        if (resourceProfile == null) {
            throw new IllegalArgumentException("resourceProfile must not be null");
        }
        FileParseStageContractValidation.requireDeadlineWithinProfile(issuedAt, deadlineAt, resourceProfile);
        safeParameters = FileParseStageContractValidation.copyInvocationSafeObjectMap(
                safeParameters,
                "safeParameters",
                false
        );
        inputArtifacts = inputArtifacts == null ? List.of() : List.copyOf(inputArtifacts);
        outputUploads = outputUploads == null ? List.of() : List.copyOf(outputUploads);
        if (inputArtifacts.isEmpty()) {
            throw new IllegalArgumentException("inputArtifacts must not be empty");
        }
        if (inputArtifacts.size() > resourceProfile.maximumArtifacts()) {
            throw new IllegalArgumentException("inputArtifacts exceeds resourceProfile maximumArtifacts");
        }
        if (outputUploads.size() > resourceProfile.maximumArtifacts()) {
            throw new IllegalArgumentException("outputUploads exceeds resourceProfile maximumArtifacts");
        }
        requireNoDuplicateInputFileCodes(inputArtifacts);
        requireNoDuplicateOutputFileCodes(outputUploads);
        writeback = FileParseStageContractValidation.copyInvocationSafeObjectMap(
                writeback,
                "writeback",
                false
        );
    }

    public Long jobId() {
        return asyncJobId;
    }

    private static void requireNoDuplicateInputFileCodes(List<StageInputArtifactRef> inputArtifacts) {
        Set<String> seen = new HashSet<>();
        for (StageInputArtifactRef artifact : inputArtifacts) {
            if (!seen.add(artifact.fileCode())) {
                throw new IllegalArgumentException("duplicate input fileCode: " + artifact.fileCode());
            }
        }
    }

    private static void requireNoDuplicateOutputFileCodes(List<FileParseOutputUpload> outputUploads) {
        Set<String> seen = new HashSet<>();
        for (FileParseOutputUpload upload : outputUploads) {
            if (!seen.add(upload.fileCode())) {
                throw new IllegalArgumentException("duplicate fileCode: " + upload.fileCode());
            }
        }
    }
}
