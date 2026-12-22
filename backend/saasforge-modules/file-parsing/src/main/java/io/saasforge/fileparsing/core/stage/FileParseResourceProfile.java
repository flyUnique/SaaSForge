package io.saasforge.fileparsing.core.stage;

public record FileParseResourceProfile(
        int maximumPages,
        int maximumArtifacts,
        long maximumBytes,
        long timeoutSeconds
) {

    public FileParseResourceProfile {
        FileParseStageContractValidation.requirePositiveInt(maximumPages, "maximumPages");
        FileParseStageContractValidation.requirePositiveInt(maximumArtifacts, "maximumArtifacts");
        FileParseStageContractValidation.requirePositiveLong(maximumBytes, "maximumBytes");
        FileParseStageContractValidation.requirePositiveLong(timeoutSeconds, "timeoutSeconds");
        if (maximumPages > FileParseStageContractValidation.MAXIMUM_PAGES_CEILING) {
            throw new IllegalArgumentException("maximumPages exceeds file parse ceiling");
        }
        if (maximumArtifacts > FileParseStageContractValidation.MAXIMUM_ARTIFACTS_CEILING) {
            throw new IllegalArgumentException("maximumArtifacts exceeds file parse ceiling");
        }
        if (maximumBytes > FileParseStageContractValidation.MAXIMUM_BYTES_CEILING) {
            throw new IllegalArgumentException("maximumBytes exceeds file parse ceiling");
        }
        if (timeoutSeconds > FileParseStageContractValidation.TIMEOUT_SECONDS_CEILING) {
            throw new IllegalArgumentException("timeoutSeconds exceeds file parse ceiling");
        }
    }
}
