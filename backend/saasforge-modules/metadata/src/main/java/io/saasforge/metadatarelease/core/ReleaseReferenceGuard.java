package io.saasforge.metadatarelease.core;

import java.util.List;
import java.util.Objects;

public final class ReleaseReferenceGuard {

    private final List<ReleaseReferencePort> references;

    public ReleaseReferenceGuard(List<ReleaseReferencePort> references) {
        this.references = List.copyOf(Objects.requireNonNull(references, "references"));
    }

    public void requireRemovable(Long appId, String resourceType, Long versionId) {
        positive(appId, "appId");
        String requiredType = text(resourceType, "resourceType");
        positive(versionId, "versionId");
        references.stream()
                .map(reference -> reference.findReference(appId, requiredType, versionId))
                .filter(Objects::nonNull)
                .findFirst()
                .ifPresent(reference -> {
                    throw new IllegalStateException(
                            "METADATA_RELEASE_RESOURCE_REFERENCED:" + reference.referenceType());
                });
    }

    @FunctionalInterface
    public interface ReleaseReferencePort {
        Reference findReference(Long appId, String resourceType, Long versionId);
    }

    public record Reference(String referenceType, long count) {
        public Reference {
            referenceType = text(referenceType, "referenceType");
            if (count <= 0) {
                throw new IllegalArgumentException("reference count must be positive");
            }
        }
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String text(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must be non-blank and trimmed");
        }
        return value;
    }
}
