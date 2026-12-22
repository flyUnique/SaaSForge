package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.Objects;

/** Carries the actual tool failure classification across the standalone runtime boundary. */
public final class ToolDebugToolFailure extends RuntimeException {
    private final FileParseToolResult.FailureKind kind;
    public ToolDebugToolFailure(FileParseToolResult.FailureKind kind,String code) {
        super(code);this.kind=Objects.requireNonNull(kind);
    }
    public ToolDebugToolFailure(FileParseToolResult.Failure failure) {this(failure.kind(),failure.code());}
    public FileParseToolResult.FailureKind kind() {return kind;}
}
