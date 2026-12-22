package io.saasforge.esign.application.command;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record ConvertEsignDocumentCommand(
        Long tenantId,
        Long sourceAppId,
        Long asyncJobId,
        String filename,
        String contentType,
        byte[] content,
        List<EsignKeywordQuery> keywords
) {

    public ConvertEsignDocumentCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        filename = requireText(filename, "filename");
        contentType = requireText(contentType, "contentType");
        content = Objects.requireNonNull(content, "content must not be null").clone();
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        keywords = List.copyOf(Objects.requireNonNull(keywords, "keywords must not be null"));
        HashSet<String> fieldKeys = new HashSet<>();
        for (EsignKeywordQuery keyword : keywords) {
            if (!fieldKeys.add(keyword.fieldKey())) {
                throw new IllegalArgumentException("keyword fieldKey must be unique: " + keyword.fieldKey());
            }
        }
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public String toString() {
        return "ConvertEsignDocumentCommand[tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                + ", asyncJobId=" + asyncJobId + ", filename=" + filename + ", contentType=" + contentType
                + ", content=<redacted>, keywordCount=" + keywords.size() + "]";
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
