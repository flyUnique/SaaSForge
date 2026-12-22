package io.saasforge.document.domain;

/** Source upload and publication must share the bounded file-read budget. */
public final class DocumentTemplateFileLimits {
    public static final int MAXIMUM_SOURCE_BYTES = 16 * 1024 * 1024;

    private DocumentTemplateFileLimits() { }
}
