package io.saasforge.esign.port;

import io.saasforge.esign.application.command.EsignKeywordQuery;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Objects;

public interface EsignDocumentProviderPort {

    interface ExecutionBound extends EsignDocumentProviderPort {
        EsignDocumentProviderPort bindDocument(EsignProviderExecution.DocumentJob execution);
        default boolean supportsUploadRecovery() { return false; }
    }

    static EsignDocumentProviderPort bind(EsignDocumentProviderPort provider, EsignProviderExecution.DocumentJob execution) {
        return provider instanceof ExecutionBound scoped ? Objects.requireNonNull(scoped.bindDocument(execution)) : provider;
    }

    ProviderDocumentReference upload(ProviderDocumentUpload request);

    ProviderDocumentState queryStatus(
            Long tenantId,
            ProviderDocumentReference reference,
            boolean requirePdfReady
    );

    DownloadedProviderDocument download(Long tenantId, ProviderDocumentReference reference, URI downloadUri);

    List<ProviderKeywordPosition> resolveKeywordPositions(
            Long tenantId,
            ProviderDocumentReference reference,
            List<EsignKeywordQuery> keywords
    );

    record ProviderDocumentUpload(
            Long tenantId,
            String filename,
            String contentType,
            byte[] content,
            boolean convertToPdf
    ) {
        public ProviderDocumentUpload {
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            filename = requireText(filename, "filename");
            contentType = requireText(contentType, "contentType");
            content = Objects.requireNonNull(content, "content must not be null").clone();
            if (content.length == 0) {
                throw new IllegalArgumentException("content must not be empty");
            }
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public String toString() {
            return "ProviderDocumentUpload[tenantId=" + tenantId + ", filename=" + filename
                    + ", contentType=" + contentType + ", content=<redacted>, convertToPdf=" + convertToPdf + "]";
        }
    }

    record ProviderDocumentReference(String providerFileId) {
        public ProviderDocumentReference {
            providerFileId = requireText(providerFileId, "providerFileId");
        }

        @Override
        public String toString() {
            return "ProviderDocumentReference[providerFileId=<redacted>]";
        }
    }

    record ProviderDocumentState(Status status, URI downloadUri, Integer pageCount) {
        public ProviderDocumentState {
            Objects.requireNonNull(status, "status must not be null");
            if (pageCount != null && pageCount < 1) {
                throw new IllegalArgumentException("pageCount must be at least 1");
            }
        }

        @Override
        public String toString() {
            return "ProviderDocumentState[status=" + status + ", downloadUri=<redacted>, pageCount=" + pageCount + "]";
        }
    }

    record DownloadedProviderDocument(String contentType, byte[] content) {
        public DownloadedProviderDocument {
            contentType = requireText(contentType, "contentType");
            content = Objects.requireNonNull(content, "content must not be null").clone();
            if (content.length == 0) {
                throw new IllegalArgumentException("content must not be empty");
            }
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public String toString() {
            return "DownloadedProviderDocument[contentType=" + contentType + ", content=<redacted>]";
        }
    }

    record ProviderKeywordPosition(String fieldKey, int pageNo, BigDecimal x, BigDecimal y) {
        public ProviderKeywordPosition {
            fieldKey = requireText(fieldKey, "fieldKey");
            if (pageNo < 1) {
                throw new IllegalArgumentException("pageNo must be at least 1");
            }
            Objects.requireNonNull(x, "x must not be null");
            Objects.requireNonNull(y, "y must not be null");
        }
    }

    enum Status { PROCESSING, COMPLETE, FAILED }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
