package io.saasforge.contract.port;

import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public interface ContractFilePort {

    StoredContractFile savePreviewFile(
            SecurityContext context,
            Long asyncJobId,
            String previewId,
            ContractPdfDocument document
    );

    Optional<StoredContractFile> findAvailablePreviewFile(
            Long tenantId, Long sourceAppId,
            String previewId,
            String fileCode,
            Instant notBefore
    );

    StoredContractFile saveGeneratedPdf(
            SecurityContext context,
            Long contractInstanceId,
            long instanceVersionNo,
            ContractPdfDocument document
    );

    StoredContractFile saveGeneratedPdf(SecurityContext context, FormalContractOutputProof proof, ContractPdfDocument document);

    Optional<StoredContractFile> recoverGeneratedPdf(SecurityContext context, FormalContractOutputProof.Generation generation);

    Optional<StoredContractFile> findAvailableGeneratedPdf(
            SecurityContext context,
            Long contractInstanceId,
            String fileCode
    );

    record StoredContractFile(
            String fileCode,
            String checksumSha256,
            String contentType,
            Instant boundAt
    ) {
        public StoredContractFile {
            fileCode = requireText(fileCode, "fileCode");
            if (checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("checksumSha256 must be a lowercase SHA-256");
            }
            if (!"application/pdf".equals(contentType)) {
                throw new IllegalArgumentException("contentType must be application/pdf");
            }
            boundAt = Objects.requireNonNull(boundAt, "boundAt must not be null");
        }

        private static String requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
            return value;
        }
    }
}
