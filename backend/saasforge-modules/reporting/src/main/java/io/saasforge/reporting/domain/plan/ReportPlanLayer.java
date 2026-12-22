package io.saasforge.reporting.domain.plan;

import java.util.List;
import java.util.Objects;

public record ReportPlanLayer(List<String> nodeKeys) {
    public ReportPlanLayer { nodeKeys = List.copyOf(Objects.requireNonNull(nodeKeys)); }
}
