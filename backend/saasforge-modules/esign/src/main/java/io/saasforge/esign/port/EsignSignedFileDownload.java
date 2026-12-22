package io.saasforge.esign.port;

import java.util.Objects;

public record EsignSignedFileDownload(String filename, String contentType, byte[] content) {
    public EsignSignedFileDownload { requireText(filename, "filename must not be blank"); requireText(contentType, "contentType must not be blank"); content = Objects.requireNonNull(content, "content must not be null").clone(); if (content.length == 0) throw new IllegalArgumentException("content must not be empty"); }
    @Override public byte[] content() { return content.clone(); }
    @Override public String toString() { return "EsignSignedFileDownload[filename=" + filename + ", contentType=" + contentType + ", content=<redacted>]"; }
    private static void requireText(String value, String message) { if (value == null || value.isBlank()) throw new IllegalArgumentException(message); }
}
