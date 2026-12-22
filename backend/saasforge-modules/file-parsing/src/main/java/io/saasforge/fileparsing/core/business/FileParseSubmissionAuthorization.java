package io.saasforge.fileparsing.core.business;

import java.util.Objects;

public record FileParseSubmissionAuthorization(
        String fileCode,
        FileParseBusinessReference businessReference,
        FileParseSourceBinding sourceBinding
) {

    public FileParseSubmissionAuthorization {
        if (fileCode == null || fileCode.isBlank() || !fileCode.equals(fileCode.trim())) {
            throw new IllegalArgumentException("fileCode must not be blank");
        }
        Objects.requireNonNull(businessReference, "businessReference must not be null");
        Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
    }
}
