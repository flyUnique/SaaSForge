package io.saasforge.fileparsing.core.preprocess;

public record FileParsePreprocessIdentity(String code, String version, String digest) {
    public FileParsePreprocessIdentity {
        if (code == null || !code.matches("[a-z][a-z0-9.-]{0,95}") || version == null || !version.matches("[A-Za-z0-9._-]{1,64}")
                || digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid exact preprocessing identity");
    }
}
