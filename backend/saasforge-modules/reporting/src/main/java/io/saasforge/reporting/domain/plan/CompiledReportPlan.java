package io.saasforge.reporting.domain.plan;

import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.domain.formula.ReportExpression;

import java.util.*;

public record CompiledReportPlan(String compilerVersion, int schemaVersion, JsonNode canonicalDefinition,
                                 Map<String, ReportPlanNode> nodes, List<ReportPlanLayer> layers,
                                 List<ReportDependency> dependencies, String definitionContentDigest,
                                 String compiledPlanDigest) {
    public CompiledReportPlan {
        if (!"report-compiler-v1".equals(compilerVersion) || schemaVersion != 1) throw new IllegalArgumentException("unsupported plan version");
        canonicalDefinition = Objects.requireNonNull(canonicalDefinition).deepCopy();
        nodes = Collections.unmodifiableMap(new TreeMap<>(Objects.requireNonNull(nodes)));
        layers = List.copyOf(Objects.requireNonNull(layers));
        dependencies = List.copyOf(Objects.requireNonNull(dependencies).stream().sorted().toList());
        Objects.requireNonNull(definitionContentDigest); Objects.requireNonNull(compiledPlanDigest);
    }
    public ReportExpression formulaForCell(String cellKey) { return nodes.values().stream().filter(ReportPlanNode.FormulaNode.class::isInstance).map(ReportPlanNode.FormulaNode.class::cast).filter(node -> node.cellKey().equals(cellKey)).findFirst().orElseThrow().expression(); }
}
