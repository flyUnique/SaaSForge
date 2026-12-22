package io.saasforge.reporting.domain.formula;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Objects;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ReportExpression.Literal.class, name = "LITERAL"),
        @JsonSubTypes.Type(value = ReportExpression.ParameterRef.class, name = "PARAM_REF"),
        @JsonSubTypes.Type(value = ReportExpression.CellRef.class, name = "CELL_REF"),
        @JsonSubTypes.Type(value = ReportExpression.RowFieldRef.class, name = "ROW_FIELD_REF"),
        @JsonSubTypes.Type(value = ReportExpression.DatasetFieldRef.class, name = "DATASET_FIELD_REF"),
        @JsonSubTypes.Type(value = ReportExpression.MetricRef.class, name = "METRIC_REF"),
        @JsonSubTypes.Type(value = ReportExpression.Unary.class, name = "UNARY"),
        @JsonSubTypes.Type(value = ReportExpression.Binary.class, name = "BINARY"),
        @JsonSubTypes.Type(value = ReportExpression.FunctionCall.class, name = "FUNCTION_CALL"),
        @JsonSubTypes.Type(value = ReportExpression.Conditional.class, name = "CONDITIONAL"),
        @JsonSubTypes.Type(value = ReportExpression.Aggregate.class, name = "AGGREGATE"),
        @JsonSubTypes.Type(value = ReportExpression.Lookup.class, name = "LOOKUP"),
        @JsonSubTypes.Type(value = ReportExpression.NodeRef.class, name = "NODE_REF"),
        @JsonSubTypes.Type(value = ReportExpression.IndexedLookup.class, name = "INDEXED_LOOKUP")
})
public sealed interface ReportExpression permits ReportExpression.Literal, ReportExpression.ParameterRef,
        ReportExpression.CellRef, ReportExpression.RowFieldRef, ReportExpression.DatasetFieldRef,
        ReportExpression.MetricRef, ReportExpression.Unary, ReportExpression.Binary,
        ReportExpression.FunctionCall, ReportExpression.Conditional, ReportExpression.Aggregate,
        ReportExpression.Lookup, ReportExpression.NodeRef, ReportExpression.IndexedLookup {

    record Literal(ReportScalar value) implements ReportExpression {
        public Literal { value = Objects.requireNonNull(value, "value"); }
    }
    record ParameterRef(String parameterKey) implements ReportExpression {
        public ParameterRef { key(parameterKey, "parameterKey"); }
    }
    record CellRef(String cellKey) implements ReportExpression {
        public CellRef { key(cellKey, "cellKey"); }
    }
    record RowFieldRef(@JsonInclude(JsonInclude.Include.NON_NULL) String regionKey, String fieldKey)
            implements ReportExpression {
        public RowFieldRef {
            if (regionKey != null) {
                key(regionKey, "regionKey");
            }
            key(fieldKey, "fieldKey");
        }

        public RowFieldRef(String fieldKey) {
            this(null, fieldKey);
        }
    }
    record DatasetFieldRef(String datasetKey, String fieldKey) implements ReportExpression {
        public DatasetFieldRef { key(datasetKey, "datasetKey"); key(fieldKey, "fieldKey"); }
    }
    record MetricRef(Long metricId, Long metricVersionId) implements ReportExpression {
        public MetricRef {
            if ((metricId == null) == (metricVersionId == null)) {
                throw new IllegalArgumentException("exactly one of metricId or metricVersionId is required");
            }
            if (metricId != null && metricId <= 0 || metricVersionId != null && metricVersionId <= 0) {
                throw new IllegalArgumentException("metric reference ID must be positive");
            }
        }
    }
    record Unary(ReportUnaryOperator operator, ReportExpression operand) implements ReportExpression {
        public Unary { operator = Objects.requireNonNull(operator, "operator"); operand = Objects.requireNonNull(operand, "operand"); }
    }
    record Binary(ReportBinaryOperator operator, ReportExpression left, ReportExpression right) implements ReportExpression {
        public Binary { operator = Objects.requireNonNull(operator, "operator"); left = Objects.requireNonNull(left, "left"); right = Objects.requireNonNull(right, "right"); }
    }
    record FunctionCall(String functionKey, List<ReportExpression> arguments) implements ReportExpression {
        public FunctionCall {
            if (functionKey == null || !functionKey.matches("[A-Z][A-Z0-9_]{0,63}")) {
                throw new IllegalArgumentException("functionKey must match [A-Z][A-Z0-9_]{0,63}");
            }
            arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        }
    }
    record Conditional(ReportExpression condition, ReportExpression whenTrue, ReportExpression whenFalse) implements ReportExpression {
        public Conditional { condition = Objects.requireNonNull(condition, "condition"); whenTrue = Objects.requireNonNull(whenTrue, "whenTrue"); whenFalse = Objects.requireNonNull(whenFalse, "whenFalse"); }
    }
    record Aggregate(ReportAggregateOperation operation, ReportAggregateScope scope, ReportExpression expression) implements ReportExpression {
        public Aggregate { operation = Objects.requireNonNull(operation, "operation"); scope = Objects.requireNonNull(scope, "scope"); expression = Objects.requireNonNull(expression, "expression"); }
    }
    record Lookup(String datasetKey, String keyField, String valueField, ReportExpression key, ReportExpression defaultValue) implements ReportExpression {
        public Lookup { ReportExpression.key(datasetKey, "datasetKey"); ReportExpression.key(keyField, "keyField"); ReportExpression.key(valueField, "valueField"); key = Objects.requireNonNull(key, "key"); }
    }
    record NodeRef(String nodeKey) implements ReportExpression {
        public NodeRef { key(nodeKey, "nodeKey"); }
    }
    record IndexedLookup(String indexKey, ReportExpression key, ReportExpression defaultValue) implements ReportExpression {
        public IndexedLookup { ReportExpression.key(indexKey, "indexKey"); key = Objects.requireNonNull(key, "key"); }
    }

    private static void key(String value, String name) {
        if (value == null || !value.matches("[a-z][a-z0-9_]{0,63}")) {
            throw new IllegalArgumentException(name + " must match [a-z][a-z0-9_]{0,63}");
        }
    }
}
