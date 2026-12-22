package io.saasforge.fileparsing.core.stage;

public record FileParseSafeError(
        String code,
        String message,
        boolean retryable
) {

    public FileParseSafeError {
        FileParseStageContractValidation.requireText(code, "code");
        FileParseStageContractValidation.requireText(message, "message");
    }
}
