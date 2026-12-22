package io.saasforge.reporting.domain.plan;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportValueType;

import java.util.List;
import java.util.Objects;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ReportPlanNode.ParameterNode.class, name = "PARAMETER"),
        @JsonSubTypes.Type(value = ReportPlanNode.DatasetNode.class, name = "DATASET"),
        @JsonSubTypes.Type(value = ReportPlanNode.LookupIndexNode.class, name = "LOOKUP_INDEX"),
        @JsonSubTypes.Type(value = ReportPlanNode.RowMapNode.class, name = "ROW_MAP"),
        @JsonSubTypes.Type(value = ReportPlanNode.AggregateNode.class, name = "AGGREGATE"),
        @JsonSubTypes.Type(value = ReportPlanNode.FormulaNode.class, name = "FORMULA"),
        @JsonSubTypes.Type(value = ReportPlanNode.SlotNode.class, name = "SLOT")
})
public sealed interface ReportPlanNode permits ReportPlanNode.ParameterNode, ReportPlanNode.DatasetNode,
        ReportPlanNode.LookupIndexNode, ReportPlanNode.RowMapNode, ReportPlanNode.AggregateNode,
        ReportPlanNode.FormulaNode, ReportPlanNode.SlotNode {
    String nodeKey();
    @JsonIgnore
    ReportPlanNodeType nodeType();
    List<String> dependencyKeys();

    record ParameterNode(String nodeKey, String parameterKey, ReportValueType valueType,
                         List<String> dependencyKeys) implements ReportPlanNode {
        public ParameterNode(String nodeKey, String parameterKey, ReportValueType valueType) {
            this(nodeKey, parameterKey, valueType, List.of());
        }
        public ParameterNode { require(nodeKey); require(parameterKey); Objects.requireNonNull(valueType); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.PARAMETER; }
    }
    record DatasetNode(String nodeKey, String datasetKey, Long datasetVersionId, List<String> dependencyKeys) implements ReportPlanNode {
        public DatasetNode { require(nodeKey); require(datasetKey); Objects.requireNonNull(datasetVersionId); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.DATASET; }
    }
    record LookupIndexNode(String nodeKey, String datasetKey, String keyField, String valueField, List<String> dependencyKeys) implements ReportPlanNode {
        public LookupIndexNode { require(nodeKey); require(datasetKey); require(keyField); require(valueField); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.LOOKUP_INDEX; }
    }
    record RowMapNode(String nodeKey, String regionKey, String datasetKey, List<String> dependencyKeys,
                      @JsonInclude(JsonInclude.Include.NON_NULL) ReportExpression rowFilter) implements ReportPlanNode {
        public RowMapNode(String nodeKey, String regionKey, String datasetKey, List<String> dependencyKeys) {
            this(nodeKey, regionKey, datasetKey, dependencyKeys, null);
        }
        public RowMapNode { require(nodeKey); require(regionKey); require(datasetKey); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.ROW_MAP; }
    }
    record AggregateNode(String nodeKey, ReportAggregateOperation operation, ReportAggregateScope scope,
                         String datasetKey, String regionKey, ReportExpression expression,
                         ReportValueType valueType, List<String> dependencyKeys) implements ReportPlanNode {
        public AggregateNode { require(nodeKey); Objects.requireNonNull(operation); Objects.requireNonNull(scope); if (datasetKey != null) require(datasetKey); if (regionKey != null) require(regionKey); Objects.requireNonNull(expression); Objects.requireNonNull(valueType); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.AGGREGATE; }
    }
    record FormulaNode(String nodeKey, String cellKey, ReportExpression expression, ReportValueType valueType, List<String> dependencyKeys) implements ReportPlanNode {
        public FormulaNode { require(nodeKey); require(cellKey); Objects.requireNonNull(expression); Objects.requireNonNull(valueType); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.FORMULA; }
    }
    record SlotNode(String nodeKey, String slotKey, List<String> dependencyKeys) implements ReportPlanNode {
        public SlotNode { require(nodeKey); require(slotKey); dependencyKeys = copy(dependencyKeys); }
        @Override public ReportPlanNodeType nodeType() { return ReportPlanNodeType.SLOT; }
    }
    private static List<String> copy(List<String> values) { return List.copyOf(Objects.requireNonNull(values)); }
    private static void require(String value) { if (value == null || value.isBlank()) throw new IllegalArgumentException("node value is required"); }
}
