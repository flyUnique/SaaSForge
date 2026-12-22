package io.saasforge.fileparsing.core.preprocess;

public class FileParsePreprocessFailure extends io.saasforge.fileparsing.core.stage.FileParseStageExecutionException {
    public enum Kind { STRUCTURE, FONT_RENDER, ENCODING, CONTENT, TEMPORARY, CONFIGURATION, AUTHORIZATION, SCOPE, BUDGET, SOURCE, GEOMETRY }
    private final Kind kind;
    private final String code;
    public FileParsePreprocessFailure(Kind kind, String code, Throwable cause) {
        super(code, kind == Kind.TEMPORARY, cause);
        this.kind = java.util.Objects.requireNonNull(kind);
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,127}")) throw new IllegalArgumentException("invalid safe error code");
        this.code = code;
    }
    public Kind kind() { return kind; }
    public String code() { return code; }
    public boolean retryable() { return kind == Kind.TEMPORARY; }
}
