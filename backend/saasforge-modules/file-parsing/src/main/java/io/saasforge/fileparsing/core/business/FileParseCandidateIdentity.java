package io.saasforge.fileparsing.core.business;

import java.util.List;

public record FileParseCandidateIdentity(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long candidateItemId,
        Long groupId,
        Long profileVersionId,
        String businessType,
        String businessId,
        String inputFileCode,
        List<FileParseCandidateSourceReference> inputReferences,
        List<FileParseCandidateSourceReference> artifactReferences
) {

    public FileParseCandidateIdentity {
        requirePositive(tenantId, "tenantId");
        requirePositive(sourceAppId, "sourceAppId");
        requirePositive(requestId, "requestId");
        if (candidateItemId != null) {
            requirePositive(candidateItemId, "candidateItemId");
        }
        if (groupId != null) {
            requirePositive(groupId, "groupId");
        }
        requirePositive(profileVersionId, "profileVersionId");
        businessType = requireText(businessType, "businessType");
        businessId = requireText(businessId, "businessId");
        inputFileCode = requireText(inputFileCode, "inputFileCode");
        inputReferences = inputReferences == null ? List.of() : List.copyOf(inputReferences);
        artifactReferences = artifactReferences == null ? List.of() : List.copyOf(artifactReferences);
    }

    public List<FileParseCandidateSourceReference> availableSourceReferences() {
        return java.util.stream.Stream.concat(inputReferences.stream(), artifactReferences.stream()).toList();
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
