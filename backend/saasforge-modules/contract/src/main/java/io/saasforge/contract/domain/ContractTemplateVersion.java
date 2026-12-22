package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ContractTemplateVersion(
        Long id,
        Long appId,
        Long templateId,
        int versionNo,
        String versionName,
        ContractTemplateVersionStatus status,
        Long documentTemplateId,
        Long documentRevisionId,
        Long documentMappingId,
        Map<String, Object> variableSchema,
        List<ContractSignerDefinition> signerSchema,
        List<ContractSignFieldDefinition> signFieldSchema,
        Map<String, Object> sampleData,
        String validationStatus,
        List<String> validationErrors,
        String changeSummary,
        Long createdBy,
        Long updatedBy,
        Long submittedBy,
        Long publishedBy,
        Long retiredBy,
        Instant createdAt,
        Instant updatedAt,
        Instant submittedAt,
        Instant publishedAt,
        Instant retiredAt,
        long rowVersionNo,
        String previewInputHash,
        String previewPdfChecksum,
        Integer previewPageCount,
        Instant previewedAt,
        ContractTemplateSigningPolicy signingPolicy,
        SigningOptions signingOptions
) {
    public ContractTemplateVersion {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        templateId = ContractSigningDomainSupport.requirePositive(templateId, "templateId");
        if (versionNo <= 0) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        versionName = ContractSigningDomainSupport.optionalText(versionName);
        status = Objects.requireNonNull(status, "status must not be null");
        if (documentTemplateId != null) {
            documentTemplateId = ContractSigningDomainSupport.requirePositive(documentTemplateId, "documentTemplateId");
        }
        if (documentRevisionId != null) {
            documentRevisionId = ContractSigningDomainSupport.requirePositive(documentRevisionId, "documentRevisionId");
        }
        if ((documentTemplateId == null) != (documentRevisionId == null)) {
            throw new IllegalArgumentException("Document template and pinned revision must be provided together");
        }
        if (documentMappingId != null) {
            documentMappingId = ContractSigningDomainSupport.requirePositive(documentMappingId, "documentMappingId");
        }
        variableSchema = ContractSigningDomainSupport.immutableSnapshot(
                variableSchema == null ? Map.of() : variableSchema
        );
        signerSchema = List.copyOf(signerSchema == null ? List.of() : signerSchema);
        signFieldSchema = List.copyOf(signFieldSchema == null ? List.of() : signFieldSchema);
        sampleData = ContractSigningDomainSupport.immutableSnapshot(sampleData == null ? Map.of() : sampleData);
        validationStatus = ContractSigningDomainSupport.requireText(validationStatus, "validationStatus");
        validationErrors = List.copyOf(validationErrors == null ? List.of() : validationErrors);
        changeSummary = ContractSigningDomainSupport.optionalText(changeSummary);
        createdBy = ContractSigningDomainSupport.requirePositive(createdBy, "createdBy");
        updatedBy = ContractSigningDomainSupport.requirePositive(updatedBy, "updatedBy");
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        rowVersionNo = ContractSigningDomainSupport.requireNonNegative(rowVersionNo, "rowVersionNo");
        validatePreviewBaseline(previewInputHash, previewPdfChecksum, previewPageCount, previewedAt);
        signingOptions = signingOptions == null ? SigningOptions.empty() : signingOptions;
        if (signingPolicy != null) {
            if (!signingPolicy.appId().equals(appId) || !signingPolicy.templateVersionId().equals(id)) {
                throw new IllegalArgumentException("signing policy must belong to the same App and template version");
            }
        }
    }

    public static ContractTemplateVersion draft(
            Long id,
            Long appId,
            Long templateId,
            int versionNo,
            String versionName,
            Long actorId,
            Instant now
    ) {
        return draft(id, appId, templateId, versionNo, versionName, null, null, null, actorId, now);
    }

    public static ContractTemplateVersion draft(
            Long id,
            Long appId,
            Long templateId,
            int versionNo,
            String versionName,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId,
            Long actorId,
            Instant now
    ) {
        return new ContractTemplateVersion(
                id,
                appId,
                templateId,
                versionNo,
                versionName,
                ContractTemplateVersionStatus.DRAFT,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                Map.of(),
                List.of(),
                List.of(),
                Map.of(),
                "NOT_VALIDATED",
                List.of(),
                null,
                actorId,
                actorId,
                null,
                null,
                null,
                now,
                now,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                null,
                SigningOptions.empty()
        );
    }

    public ContractTemplateVersion saveConfiguration(
            Long newDocumentTemplateId,
            Long newDocumentRevisionId,
            Long newDocumentMappingId,
            Map<String, Object> newVariableSchema,
            List<ContractSignerDefinition> newSignerSchema,
            List<ContractSignFieldDefinition> newSignFieldSchema,
            Map<String, Object> newSampleData,
            ContractTemplateSigningPolicy newSigningPolicy,
            SigningOptions newSigningOptions,
            String newChangeSummary,
            Long actorId,
            Instant changedAt
    ) {
        return saveConfiguration(
                versionName,
                newDocumentTemplateId,
                newDocumentRevisionId,
                newDocumentMappingId,
                newVariableSchema,
                newSignerSchema,
                newSignFieldSchema,
                newSampleData,
                newSigningPolicy,
                newSigningOptions,
                newChangeSummary,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                actorId,
                changedAt
        );
    }

    public ContractTemplateVersion saveConfiguration(
            String newVersionName,
            Long newDocumentTemplateId,
            Long newDocumentRevisionId,
            Long newDocumentMappingId,
            Map<String, Object> newVariableSchema,
            List<ContractSignerDefinition> newSignerSchema,
            List<ContractSignFieldDefinition> newSignFieldSchema,
            Map<String, Object> newSampleData,
            ContractTemplateSigningPolicy newSigningPolicy,
            SigningOptions newSigningOptions,
            String newChangeSummary,
            String newPreviewInputHash,
            String newPreviewPdfChecksum,
            Integer newPreviewPageCount,
            Instant newPreviewedAt,
            Long actorId,
            Instant changedAt
    ) {
        requireMutable();
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return copy(
                newVersionName,
                ContractTemplateVersionStatus.DRAFT,
                newDocumentTemplateId,
                newDocumentRevisionId,
                newDocumentMappingId,
                newVariableSchema,
                newSignerSchema,
                newSignFieldSchema,
                newSampleData,
                "NOT_VALIDATED",
                List.of(),
                newChangeSummary,
                actorId,
                submittedBy,
                publishedBy,
                retiredBy,
                transitionAt,
                submittedAt,
                publishedAt,
                retiredAt,
                rowVersionNo + 1,
                newPreviewInputHash,
                newPreviewPdfChecksum,
                newPreviewPageCount,
                newPreviewedAt,
                newSigningPolicy,
                newSigningOptions
        );
    }

    public ContractTemplateVersion markValidation(List<String> errors, Long actorId, Instant changedAt) {
        requireMutable();
        List<String> immutableErrors = List.copyOf(Objects.requireNonNull(errors, "errors must not be null"));
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        boolean valid = immutableErrors.isEmpty();
        return copy(
                versionName,
                valid ? ContractTemplateVersionStatus.VALIDATED : ContractTemplateVersionStatus.DRAFT,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                variableSchema,
                signerSchema,
                signFieldSchema,
                sampleData,
                valid ? "VALID" : "INVALID",
                immutableErrors,
                changeSummary,
                actorId,
                actorId,
                publishedBy,
                retiredBy,
                transitionAt,
                transitionAt,
                publishedAt,
                retiredAt,
                rowVersionNo + 1,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                signingPolicy,
                signingOptions
        );
    }

    public ContractTemplateVersion publish(Long actorId, Instant changedAt) {
        if (status != ContractTemplateVersionStatus.VALIDATED || !"VALID".equals(validationStatus)) {
            throw new IllegalStateException("only a valid template version can be published");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return copy(
                versionName,
                ContractTemplateVersionStatus.PUBLISHED,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                variableSchema,
                signerSchema,
                signFieldSchema,
                sampleData,
                validationStatus,
                validationErrors,
                changeSummary,
                actorId,
                submittedBy,
                actorId,
                retiredBy,
                transitionAt,
                submittedAt,
                transitionAt,
                retiredAt,
                rowVersionNo + 1,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                signingPolicy,
                signingOptions
        );
    }

    public ContractTemplateVersion retire(Long actorId, Instant changedAt) {
        if (status != ContractTemplateVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only a published template version can be retired");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return copy(
                versionName,
                ContractTemplateVersionStatus.RETIRED,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                variableSchema,
                signerSchema,
                signFieldSchema,
                sampleData,
                validationStatus,
                validationErrors,
                changeSummary,
                actorId,
                submittedBy,
                publishedBy,
                actorId,
                transitionAt,
                submittedAt,
                publishedAt,
                transitionAt,
                rowVersionNo + 1,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                signingPolicy,
                signingOptions
        );
    }

    public ContractTemplateVersion restorePublished(Long actorId, Instant changedAt) {
        if (status != ContractTemplateVersionStatus.RETIRED) {
            throw new IllegalStateException("only a retired template version can be restored");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return copy(
                versionName,
                ContractTemplateVersionStatus.PUBLISHED,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                variableSchema,
                signerSchema,
                signFieldSchema,
                sampleData,
                validationStatus,
                validationErrors,
                changeSummary,
                actorId,
                submittedBy,
                actorId,
                null,
                transitionAt,
                submittedAt,
                transitionAt,
                null,
                rowVersionNo + 1,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                signingPolicy,
                signingOptions
        );
    }

    public boolean isPublished() {
        return status == ContractTemplateVersionStatus.PUBLISHED;
    }

    public boolean hasPreviewBaseline() {
        return previewInputHash != null;
    }

    private void requireMutable() {
        if (status != ContractTemplateVersionStatus.DRAFT && status != ContractTemplateVersionStatus.VALIDATED) {
            throw new IllegalStateException("published or retired template version is immutable");
        }
    }

    /** Fresh target proof for a legal native RETIRED restoration; historical source proof is never reused. */
    public ContractTemplateVersion restorePublishedWithPreview(String inputHash, String checksum, int pageCount,
            Instant validatedAt, Long actorId, Instant changedAt) {
        ContractTemplateVersion restored = restorePublished(actorId, changedAt);
        if (inputHash == null || !inputHash.matches("[0-9a-f]{64}") || checksum == null || !checksum.matches("[0-9a-f]{64}")
                || pageCount <= 0 || validatedAt == null || validatedAt.isAfter(changedAt)) {
            throw new IllegalArgumentException("Qualified target preview required");
        }
        return restored.copy(restored.versionName(), restored.status(), restored.documentTemplateId(), restored.documentRevisionId(),
                restored.documentMappingId(), restored.variableSchema(), restored.signerSchema(), restored.signFieldSchema(), restored.sampleData(),
                "VALID", List.of(), restored.changeSummary(), restored.updatedBy(), restored.submittedBy(), restored.publishedBy(), restored.retiredBy(),
                restored.updatedAt(), restored.submittedAt(), restored.publishedAt(), restored.retiredAt(), restored.rowVersionNo(),
                inputHash, checksum, pageCount, validatedAt, restored.signingPolicy(), restored.signingOptions());
    }

    private ContractTemplateVersion copy(
            String newVersionName,
            ContractTemplateVersionStatus newStatus,
            Long newDocumentTemplateId,
            Long newDocumentRevisionId,
            Long newDocumentMappingId,
            Map<String, Object> newVariableSchema,
            List<ContractSignerDefinition> newSignerSchema,
            List<ContractSignFieldDefinition> newSignFieldSchema,
            Map<String, Object> newSampleData,
            String newValidationStatus,
            List<String> newValidationErrors,
            String newChangeSummary,
            Long newUpdatedBy,
            Long newSubmittedBy,
            Long newPublishedBy,
            Long newRetiredBy,
            Instant newUpdatedAt,
            Instant newSubmittedAt,
            Instant newPublishedAt,
            Instant newRetiredAt,
            long newRowVersionNo,
            String newPreviewInputHash,
            String newPreviewPdfChecksum,
            Integer newPreviewPageCount,
            Instant newPreviewedAt,
            ContractTemplateSigningPolicy newSigningPolicy,
            SigningOptions newSigningOptions
    ) {
        return new ContractTemplateVersion(
                id,
                appId,
                templateId,
                versionNo,
                newVersionName,
                newStatus,
                newDocumentTemplateId,
                newDocumentRevisionId,
                newDocumentMappingId,
                newVariableSchema,
                newSignerSchema,
                newSignFieldSchema,
                newSampleData,
                newValidationStatus,
                newValidationErrors,
                newChangeSummary,
                createdBy,
                newUpdatedBy,
                newSubmittedBy,
                newPublishedBy,
                newRetiredBy,
                createdAt,
                newUpdatedAt,
                newSubmittedAt,
                newPublishedAt,
                newRetiredAt,
                newRowVersionNo,
                newPreviewInputHash,
                newPreviewPdfChecksum,
                newPreviewPageCount,
                newPreviewedAt,
                newSigningPolicy,
                newSigningOptions
        );
    }

    private static void validatePreviewBaseline(
            String inputHash,
            String pdfChecksum,
            Integer pageCount,
            Instant previewedAt
    ) {
        int present = (inputHash == null ? 0 : 1)
                + (pdfChecksum == null ? 0 : 1)
                + (pageCount == null ? 0 : 1)
                + (previewedAt == null ? 0 : 1);
        if (present != 0 && present != 4) {
            throw new IllegalArgumentException("preview baseline must be entirely null or entirely present");
        }
        if (present == 0) {
            return;
        }
        if (!inputHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("previewInputHash must be a lowercase SHA-256");
        }
        if (!pdfChecksum.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("previewPdfChecksum must be a lowercase SHA-256");
        }
        if (pageCount < 1) {
            throw new IllegalArgumentException("previewPageCount must be positive");
        }
    }

    public record SigningOptions(
            List<ContractTemplateEntityOption> entities,
            List<ContractTemplateSignerOption> signers,
            List<ContractTemplateSealOption> seals
    ) {
        public SigningOptions {
            entities = List.copyOf(entities == null ? List.of() : entities);
            signers = List.copyOf(signers == null ? List.of() : signers);
            seals = List.copyOf(seals == null ? List.of() : seals);
        }

        public static SigningOptions empty() {
            return new SigningOptions(List.of(), List.of(), List.of());
        }
    }

    public record ContractTemplateEntityOption(Long id, Long signingEntityId, boolean defaultOption) {
        public ContractTemplateEntityOption {
            id = ContractSigningDomainSupport.requirePositive(id, "entityOptionId");
            signingEntityId = ContractSigningDomainSupport.requirePositive(signingEntityId, "signingEntityId");
        }
    }

    public record ContractTemplateSignerOption(Long id, Long signingAuthorizationId, boolean defaultOption) {
        public ContractTemplateSignerOption {
            id = ContractSigningDomainSupport.requirePositive(id, "signerOptionId");
            signingAuthorizationId = ContractSigningDomainSupport.requirePositive(
                    signingAuthorizationId,
                    "signingAuthorizationId"
            );
        }
    }

    public record ContractTemplateSealOption(Long id, Long sealProfileId, boolean defaultOption) {
        public ContractTemplateSealOption {
            id = ContractSigningDomainSupport.requirePositive(id, "sealOptionId");
            sealProfileId = ContractSigningDomainSupport.requirePositive(sealProfileId, "sealProfileId");
        }
    }
}
