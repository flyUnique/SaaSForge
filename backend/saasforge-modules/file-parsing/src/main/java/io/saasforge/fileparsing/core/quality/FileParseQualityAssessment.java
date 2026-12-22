package io.saasforge.fileparsing.core.quality;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Read-only assessment; processors and credentials are selected only by the frozen Profile. */
public record FileParseQualityAssessment(Decision decision, List<Repair> repairs) {
    public FileParseQualityAssessment {
        Objects.requireNonNull(decision, "quality decision is required");
        repairs = List.copyOf(repairs);
        if (repairs.size() > 512 || repairs.stream().map(Repair::unitCode).distinct().count() != repairs.size()
                || (decision == Decision.REPAIR_REQUIRED) != !repairs.isEmpty()) {
            throw new IllegalArgumentException("repair decision requires one to 512 distinct root units");
        }
    }

    public enum Decision { ACCEPT, REPAIR_REQUIRED, REJECT }

    public record Repair(String unitCode, String reasonCode) {
        public Repair {
            if (unitCode == null || !unitCode.matches("[A-Za-z0-9_.:-]{1,160}")
                    || reasonCode == null || !reasonCode.matches("[A-Z][A-Z0-9_]{0,127}")) {
                throw new IllegalArgumentException("quality repair must identify a bounded root and machine reason");
            }
        }
    }

    public static FileParseQualityAssessment accepted() {
        return new FileParseQualityAssessment(Decision.ACCEPT, List.of());
    }

    public void requireAllowedRoots(Set<String> allowedRoots) {
        if (repairs.stream().anyMatch(repair -> !allowedRoots.contains(repair.unitCode()))) {
            throw new IllegalArgumentException("quality assessment cannot repair another group's root");
        }
    }
}
