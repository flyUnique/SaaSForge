package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Internal propagation of an authoritative native failure; it never invents a content reason. */
public final class FileParseExtractionNativeFailure extends RuntimeException {
    private final FileParseToolResult.Failure failure;
    public FileParseExtractionNativeFailure(FileParseToolResult.Failure failure) {super(failure.code());this.failure=java.util.Objects.requireNonNull(failure);}
    public FileParseToolResult.Failure failure() {return failure;}
}
