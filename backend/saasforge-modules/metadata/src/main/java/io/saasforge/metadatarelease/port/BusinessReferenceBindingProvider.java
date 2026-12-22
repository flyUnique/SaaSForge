package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.BindingScope;

import java.util.List;
import java.util.Optional;

/** Business modules register authorized target lookups; the platform has no built-in business namespace. */
public interface BusinessReferenceBindingProvider {
    String namespace();
    CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, EnvironmentBindingResolver.CandidateQuery query);
    Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String targetKey);

    record TargetReference(String key, String label, String schemaDigest, String targetConfigRevision, String targetEvidenceDigest) {
        public TargetReference {
            if (key == null || key.isBlank() || key.length() > 256 || label == null || label.isBlank() || label.length() > 256
                    || schemaDigest == null || !schemaDigest.matches("[0-9a-f]{64}") || targetConfigRevision == null
                    || targetConfigRevision.isBlank() || targetConfigRevision.length() > 256 || targetEvidenceDigest == null
                    || !targetEvidenceDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid business binding target");
        }
    }
    record CandidatePage(List<TargetReference> items, Integer nextOffset) {
        public CandidatePage {
            items = List.copyOf(items);
            if (items.size() > 100 || nextOffset != null && nextOffset < 1) throw new IllegalArgumentException("invalid business binding candidate page");
        }
    }
}
