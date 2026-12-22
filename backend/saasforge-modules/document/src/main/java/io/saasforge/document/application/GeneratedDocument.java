package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateType;

import java.util.Arrays;
import java.util.Objects;

public record GeneratedDocument(
        String filename,
        String contentType,
        DocumentTemplateType templateType,
        String templateCode,
        String templateVersion,
        String mappingCode,
        byte[] content
) {

    public GeneratedDocument {
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        templateType = Objects.requireNonNull(templateType, "templateType must not be null");
        requireText(templateCode, "templateCode must not be blank");
        requireText(templateVersion, "templateVersion must not be blank");
        content = Objects.requireNonNull(content, "content must not be null").clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof GeneratedDocument that)) {
            return false;
        }
        return filename.equals(that.filename)
                && contentType.equals(that.contentType)
                && templateType == that.templateType
                && templateCode.equals(that.templateCode)
                && templateVersion.equals(that.templateVersion)
                && Objects.equals(mappingCode, that.mappingCode)
                && Arrays.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(filename, contentType, templateType, templateCode, templateVersion, mappingCode);
        result = 31 * result + Arrays.hashCode(content);
        return result;
    }

    @Override
    public String toString() {
        return "GeneratedDocument[filename=%s, contentType=%s, templateType=%s, templateCode=%s, templateVersion=%s, mappingCode=%s, contentSize=%d]"
                .formatted(filename, contentType, templateType, templateCode, templateVersion, mappingCode, content.length);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
