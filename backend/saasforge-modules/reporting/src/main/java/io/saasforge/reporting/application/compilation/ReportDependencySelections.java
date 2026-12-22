package io.saasforge.reporting.application.compilation;

import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.domain.plan.ReportDependencyType;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Complete explicit version choices for installation publication, separate from the report head intent. */
public record ReportDependencySelections(Map<Reference, Selection> selections) {
    public ReportDependencySelections {
        selections = Map.copyOf(Objects.requireNonNull(selections, "selections"));
    }

    public void requireReferences(Set<Reference> references) {
        if (!selections.keySet().containsAll(references)) {
            throw new IllegalArgumentException("REPORT_PUBLICATION_SELECTION_INCOMPLETE");
        }
        if (!references.equals(selections.keySet())) {
            throw new IllegalArgumentException("REPORT_PUBLICATION_SELECTION_MISMATCH");
        }
    }

    public ReportDependencyResolutionMode mode(ReportDependencyType type, Long versionId, boolean locking) {
        Selection selection = selections.get(new Reference(type, versionId));
        if (selection == null) throw new IllegalArgumentException("REPORT_PUBLICATION_SELECTION_INCOMPLETE");
        return switch (selection) {
            case CURRENT -> locking ? ReportDependencyResolutionMode.LOCK_FOR_PUBLICATION : ReportDependencyResolutionMode.INSPECT;
            case PINNED -> locking ? ReportDependencyResolutionMode.LOCK_PINNED_FOR_PUBLICATION : ReportDependencyResolutionMode.INSPECT_PINNED;
        };
    }

    public enum Selection { CURRENT, PINNED }

    public record Reference(ReportDependencyType type, Long versionId) {
        public Reference {
            if (type != ReportDependencyType.BI_DATASET_VERSION && type != ReportDependencyType.BI_METRIC_VERSION) {
                throw new IllegalArgumentException("REPORT_PUBLICATION_SELECTION_TYPE_INVALID");
            }
            if (versionId == null || versionId <= 0) {
                throw new IllegalArgumentException("REPORT_PUBLICATION_EXACT_VERSION_REQUIRED");
            }
        }
    }
}
