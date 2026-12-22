package io.saasforge.contract.port;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public interface ContractDocumentRenderPort {

    void validateReference(Long appId, Long documentTemplateId, Long documentRevisionId, Long documentMappingId);

    RenderedContractDocument render(ContractRenderRequest request);

    record ContractRenderRequest(
            Long appId,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId,
            Map<String, Object> businessData,
            FormalContractSourceProof.Owner formalOwner
    ) {
        public ContractRenderRequest(Long appId, Long documentTemplateId, Long documentRevisionId,
                Long documentMappingId, Map<String, Object> businessData) {
            this(appId, documentTemplateId, documentRevisionId, documentMappingId, businessData, null);
        }

        public ContractRenderRequest {
            Objects.requireNonNull(appId, "appId must not be null");
            Objects.requireNonNull(documentTemplateId, "documentTemplateId must not be null");
            if (documentRevisionId == null || documentRevisionId <= 0) throw new IllegalArgumentException("Pinned Document revision required");
            Objects.requireNonNull(documentMappingId, "documentMappingId must not be null");
            businessData = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(
                    businessData, "businessData must not be null")));
        }
    }

    record RenderedContractDocument(String filename, String contentType, byte[] content) {
        public RenderedContractDocument {
            if (filename == null || filename.isBlank()) {
                throw new IllegalArgumentException("filename must not be blank");
            }
            if (contentType == null || contentType.isBlank()) {
                throw new IllegalArgumentException("contentType must not be blank");
            }
            content = Objects.requireNonNull(content, "content must not be null").clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof RenderedContractDocument that
                    && filename.equals(that.filename) && contentType.equals(that.contentType)
                    && Arrays.equals(content, that.content);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(filename, contentType) + Arrays.hashCode(content);
        }
    }
}
