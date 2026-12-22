package io.saasforge.fileparsing.port.toolflow;

/** Explicit, verified compatibility of one historical App-owned OCR target and its managed replacement. */
@FunctionalInterface
public interface FileParseOcrTargetEquivalence {
    record Check(Long sourceAppId, String profileCode, String profileVersion, String profileDigest,
            String toolCode, String toolVersion, String parametersDigest,
            String originalBindingDigest, String originalImplementationDigest,
            String replacementBindingDigest, String replacementImplementationDigest) { }

    boolean permits(Check check);
}
