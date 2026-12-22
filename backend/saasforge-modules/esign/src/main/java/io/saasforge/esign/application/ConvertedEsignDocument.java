package io.saasforge.esign.application;

import io.saasforge.common.crypto.Sha256Digests;
import java.util.List;
import java.util.Objects;

public record ConvertedEsignDocument(
        String filename,
        String contentType,
        byte[] pdfContent,
        int pageCount,
        String pdfChecksum,
        List<KeywordMatch> keywordMatches
) {

    public ConvertedEsignDocument {
        filename = requireText(filename, "filename");
        contentType = requireText(contentType, "contentType");
        pdfContent = Objects.requireNonNull(pdfContent, "pdfContent must not be null").clone();
        if (pdfContent.length == 0) {
            throw new IllegalArgumentException("pdfContent must not be empty");
        }
        if (pageCount < 1) {
            throw new IllegalArgumentException("pageCount must be at least 1");
        }
        pdfChecksum = requireText(pdfChecksum, "pdfChecksum");
        if (!pdfChecksum.matches("[0-9a-f]{64}") || !pdfChecksum.equals(checksum(pdfContent))) {
            throw new IllegalArgumentException("pdfChecksum must be the lowercase SHA-256 of pdfContent");
        }
        keywordMatches = List.copyOf(Objects.requireNonNull(keywordMatches, "keywordMatches must not be null"));
    }

    @Override
    public byte[] pdfContent() {
        return pdfContent.clone();
    }

    @Override
    public String toString() {
        return "ConvertedEsignDocument[filename=" + filename + ", contentType=" + contentType
                + ", pdfContent=<redacted>, pageCount=" + pageCount + ", pdfChecksum=" + pdfChecksum
                + ", keywordMatches=" + keywordMatches + "]";
    }

    public record KeywordMatch(String fieldKey, int occurrence, int pageNo, String x, String y) {

        public KeywordMatch {
            fieldKey = requireText(fieldKey, "fieldKey");
            if (occurrence < 1 || pageNo < 1) {
                throw new IllegalArgumentException("occurrence and pageNo must be at least 1");
            }
            x = requireText(x, "x");
            y = requireText(y, "y");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String checksum(byte[] content) {
        return Sha256Digests.bytes(content);
    }
}
