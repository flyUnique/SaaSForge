package io.saasforge.ocr.application;

import io.saasforge.common.crypto.Sha256Digests;

import java.net.URI;
import java.util.Set;

/** Caller-supplied source forwarded directly to the selected OCR provider, without local fetching. */
public record OcrUrlInput(URI url, String filename, String contentType, Integer imageWidth, Integer imageHeight) {
    private static final Set<String> CONTENT_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    public OcrUrlInput(URI url, String filename, String contentType) {
        this(url, filename, contentType, null, null);
    }

    public OcrUrlInput {
        if (url == null || !url.isAbsolute() || url.isOpaque() || url.getHost() == null || url.getHost().isBlank()
                || !("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))
                || url.getRawUserInfo() != null || url.getRawFragment() != null
                || url.getPort() < -1 || url.getPort() == 0 || url.getPort() > 65535
                || filename == null || filename.isBlank() || contentType == null || !CONTENT_TYPES.contains(contentType)
                || (imageWidth == null) != (imageHeight == null)
                || (imageWidth != null && (imageWidth < 1 || imageHeight < 1))) {
            throw new IllegalArgumentException("OCR URL source and image metadata must be valid");
        }
    }

    public String digest() {
        return Sha256Digests.framed(url.toString(), filename, contentType, String.valueOf(imageWidth), String.valueOf(imageHeight));
    }

    @Override
    public String toString() {
        return "OcrUrlInput[digest=" + digest() + "]";
    }
}
