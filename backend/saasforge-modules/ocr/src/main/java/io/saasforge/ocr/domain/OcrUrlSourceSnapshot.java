package io.saasforge.ocr.domain;

import io.saasforge.security.crypto.EncryptedCredential;

/** External input snapshot: a public URL or an encrypted credential-bearing URL, never both. */
public record OcrUrlSourceSnapshot(String url, EncryptedCredential credential, String filename, String contentType,
        Integer imageWidth, Integer imageHeight, String digest) {

    public OcrUrlSourceSnapshot {
        if ((url == null) == (credential == null) || (url != null && url.isBlank())
                || filename == null || filename.isBlank() || contentType == null || contentType.isBlank()
                || (imageWidth == null) != (imageHeight == null)
                || (imageWidth != null && (imageWidth < 1 || imageHeight < 1))
                || digest == null || !digest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("OCR URL source snapshot is invalid");
        }
    }

    @Override
    public String toString() {
        return "OcrUrlSourceSnapshot[digest=" + digest + "]";
    }
}
