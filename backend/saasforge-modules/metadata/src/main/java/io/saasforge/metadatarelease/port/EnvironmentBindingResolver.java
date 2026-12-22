package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import java.util.List;
import java.util.Objects;

public interface EnvironmentBindingResolver {
    BindingValue.Kind kind();
    default java.util.Set<String> requiredPermissions() { return java.util.Set.of(); }
    BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query);
    ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value);
    ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding);

    record CandidateQuery(int offset, int limit, String search) {
        public CandidateQuery {
            if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("invalid candidate page");
            search = search == null ? "" : search.trim();
            if (search.length() > 256) throw new IllegalArgumentException("search is too long");
        }
    }
    record BindingCandidatePage(List<BindingCandidate> items, Integer nextOffset) {
        public BindingCandidatePage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (items.size() > 100) throw new IllegalArgumentException("candidate page is too large");
            if (nextOffset != null && nextOffset < 1) throw new IllegalArgumentException("invalid nextOffset");
        }

        public static BindingCandidatePage slice(List<BindingCandidate> available, CandidateQuery query) {
            int end = (int) Math.min((long) available.size(), (long) query.offset() + query.limit());
            if (query.offset() >= available.size()) return new BindingCandidatePage(List.of(), null);
            return new BindingCandidatePage(available.subList(query.offset(), end), end < available.size() ? end : null);
        }
    }

    record BindingCandidate(BindingValue value, String label, String targetConfigRevision) {
        public BindingCandidate {
            Objects.requireNonNull(value, "value must not be null");
            if (label == null || label.isBlank() || label.length() > 256) throw new IllegalArgumentException("invalid label");
            if (targetConfigRevision == null || targetConfigRevision.isBlank()) throw new IllegalArgumentException("invalid targetConfigRevision");
        }
    }
}
