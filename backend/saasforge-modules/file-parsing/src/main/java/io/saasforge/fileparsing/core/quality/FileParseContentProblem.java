package io.saasforge.fileparsing.core.quality;

/** Safe issue identity; contains no extracted value or arbitrary diagnostic text. */
public record FileParseContentProblem(FileParseContentFailureReason reason, String code, String target) {
    public FileParseContentProblem {
        if (reason == null || code == null || !code.matches("[A-Z][A-Z0-9_]{1,159}")
                || !ExtractionQualityPolicy.validPointer(target, 1024, 1024)) {
            throw new IllegalArgumentException("content problem requires a typed reason, safe code and bounded pointer");
        }
    }
}
