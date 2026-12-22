package io.saasforge.ocr.application;

/** References a server registration; callers cannot supply execution options. */
public record OcrProfileSelection(String code, String version) {
    public OcrProfileSelection {
        if (code == null || !code.matches("[a-z0-9][a-z0-9._-]{0,63}") || version == null
                || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("OCR profile code and version are required");
        }
    }
}
