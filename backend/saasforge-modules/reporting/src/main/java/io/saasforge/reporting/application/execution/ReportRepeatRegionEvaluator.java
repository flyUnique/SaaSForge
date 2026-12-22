package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportEvaluationContext;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportRepeatRegionEvaluator {

    private final ReportExpressionEvaluator expressionEvaluator;
    private final ReportAggregateEvaluator aggregateEvaluator;

    public ReportRepeatRegionEvaluator(ReportExpressionEvaluator expressionEvaluator,
                                       ReportAggregateEvaluator aggregateEvaluator) {
        this.expressionEvaluator = Objects.requireNonNull(expressionEvaluator, "expressionEvaluator");
        this.aggregateEvaluator = Objects.requireNonNull(aggregateEvaluator, "aggregateEvaluator");
    }

    public ReportRepeatRegionResult evaluate(ReportRepeatRegion region, ReportTable table,
                                             Map<String, ReportExpression> itemExpressions,
                                             ReportEvaluationContext context, int serverMaximumRows,
                                             ReportCancellationProbe cancellationProbe) {
        return evaluate(region, table, itemExpressions, context, serverMaximumRows, cancellationProbe, region.rowFilter());
    }

    public ReportRepeatRegionResult evaluate(ReportRepeatRegion region, ReportTable table,
                                             Map<String, ReportExpression> itemExpressions,
                                             ReportEvaluationContext context, int serverMaximumRows,
                                             ReportCancellationProbe cancellationProbe, ReportExpression rowFilter) {
        return evaluate(region, table, itemExpressions, context, serverMaximumRows, cancellationProbe, rowFilter, Set.of());
    }

    public ReportRepeatRegionResult evaluate(ReportRepeatRegion region, ReportTable table,
                                             Map<String, ReportExpression> itemExpressions,
                                             ReportEvaluationContext context, int serverMaximumRows,
                                             ReportCancellationProbe cancellationProbe, ReportExpression rowFilter,
                                             Set<String> groupCellKeys) {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(itemExpressions, "itemExpressions");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(cancellationProbe, "cancellationProbe");
        if (serverMaximumRows <= 0) {
            throw new IllegalArgumentException("serverMaximumRows must be positive");
        }

        cancellationProbe.checkCancelled();
        int maximumRows = Math.min(region.maximumRows(), serverMaximumRows);

        Map<String, ReportExpression.Aggregate> aggregateExpressions = aggregateExpressions(itemExpressions);
        validateAggregateScopes(region, aggregateExpressions);
        Map<String, ReportExpression.Aggregate> regionAggregateExpressions =
                aggregateExpressionsWithScope(aggregateExpressions, ReportAggregateScope.CURRENT_REGION);
        Map<String, ReportExpression.Aggregate> groupAggregateExpressions =
                aggregateExpressionsWithScope(aggregateExpressions, ReportAggregateScope.CURRENT_GROUP);
        Map<String, ReportAggregateEvaluator.Accumulator> regionAggregateValues = accumulators(regionAggregateExpressions);
        LinkedHashMap<ReportScalar, GroupAccumulator> groups = new LinkedHashMap<>();
        List<RowAccumulator> rowAccumulators = new ArrayList<>();
        Set<ReportScalar> rowKeys = region.rowKeyField() == null ? Set.of() : new HashSet<>();

        for (int rowIndex = 0; rowIndex < table.rows().size(); rowIndex++) {
            if (rowIndex > 0 && rowIndex % 256 == 0) cancellationProbe.checkCancelled();
            ReportRow currentRow = table.rows().get(rowIndex);
            ReportEvaluationContext rowContext = context.withCurrentRow(currentRow);
            if (rowFilter != null) {
                ReportScalar included = expressionEvaluator.evaluate(rowFilter, rowContext);
                if (included instanceof ReportScalar.NullValue) continue;
                if (!(included instanceof ReportScalar.BooleanValue flag)) {
                    throw new ReportFormulaException("RepeatRegion row filter must evaluate to BOOLEAN");
                }
                if (!flag.value()) continue;
            }
            if (rowAccumulators.size() >= maximumRows) {
                throw new ReportFormulaException("RepeatRegion " + region.regionKey() + " exceeds " + maximumRows + " rows");
            }
            ReportScalar rowKey = region.rowKeyField() == null ? ReportScalar.nullValue()
                    : currentRow.values().getOrDefault(region.rowKeyField(), ReportScalar.nullValue());
            if (region.rowKeyField() != null && !rowKeys.add(rowKey)) {
                throw new ReportFormulaException("RepeatRegion " + region.regionKey() + " has duplicate rowKey: " + rowKey);
            }

            GroupAccumulator group = null;
            if (region.groupByField() != null) {
                ReportScalar groupValue = region.groupByExpression() == null
                        ? currentRow.values().getOrDefault(region.groupByField(), ReportScalar.nullValue())
                        : expressionEvaluator.evaluate(region.groupByExpression(), rowContext);
                if (region.groupByExpression() != null && !(groupValue instanceof ReportScalar.TextValue)) {
                    throw new ReportFormulaException("RepeatRegion group expression must evaluate to TEXT");
                }
                group = groups.computeIfAbsent(groupValue, ignored -> new GroupAccumulator(groupValue,
                        accumulators(groupAggregateExpressions)));
            }
            rowAccumulators.add(new RowAccumulator(rowIndex, rowKey, currentRow, group));
            for (Map.Entry<String, ReportExpression.Aggregate> entry : aggregateExpressions.entrySet()) {
                ReportScalar value = expressionEvaluator.evaluate(entry.getValue().expression(), rowContext);
                if (entry.getValue().scope() == ReportAggregateScope.CURRENT_REGION) {
                    regionAggregateValues.get(entry.getKey()).add(value);
                } else if (entry.getValue().scope() == ReportAggregateScope.CURRENT_GROUP && group != null) {
                    group.aggregateValues.get(entry.getKey()).add(value);
                }
            }
        }

        Map<String, ReportScalar> regionAggregates = aggregates(regionAggregateValues, cancellationProbe);
        for (GroupAccumulator group : groups.values()) {
            group.aggregateResults.putAll(aggregates(group.aggregateValues, cancellationProbe));
        }

        ReportEvaluationContext regionContext = context.withNodeOverrides(regionAggregates);
        List<ReportRepeatRowResult> rows = new ArrayList<>(rowAccumulators.size());
        for (int index = 0; index < rowAccumulators.size(); index++) {
            RowAccumulator row = rowAccumulators.get(index);
            ReportEvaluationContext rowContext = (row.group == null ? regionContext
                    : regionContext.withNodeOverrides(row.group.aggregateResults)).withCurrentRow(row.currentRow);
            Map<String, ReportScalar> scopedAggregateValues = rowContext.nodeValues();
            LinkedHashMap<String, ReportScalar> calculatedCells = new LinkedHashMap<>();
            for (Map.Entry<String, ReportExpression> entry : itemExpressions.entrySet()) {
                ReportEvaluationContext cellContext = rowContext;
                if (row.group != null && groupCellKeys.contains(entry.getKey()) && region.groupByExpression() != null) {
                    Map<String, ReportScalar> groupFields = new LinkedHashMap<>(row.currentRow.values());
                    groupFields.put(region.groupByField(), row.group.groupValue);
                    cellContext = rowContext.withCurrentRow(new ReportRow(groupFields));
                }
                ReportScalar value = entry.getValue() instanceof ReportExpression.Aggregate
                        ? scopedAggregateValues.get(entry.getKey())
                        : expressionEvaluator.evaluate(entry.getValue(), cellContext);
                calculatedCells.put(entry.getKey(), value);
                rowContext = rowContext.withCalculatedCell(entry.getKey(), value);
            }
            ReportRepeatRowResult rowResult = new ReportRepeatRowResult(row.rowIndex, row.rowKey,
                    row.currentRow.values(), calculatedCells,
                    region.groupByExpression() == null || row.group == null ? null : row.group.groupValue);
            rows.add(rowResult);
            if (row.group != null) {
                for (String key : groupCellKeys) {
                    if (calculatedCells.containsKey(key)) row.group.aggregateResults.putIfAbsent(key, calculatedCells.get(key));
                }
                row.group.rows.add(rowResult);
            }
            if ((index + 1) % 256 == 0) {
                cancellationProbe.checkCancelled();
            }
        }

        return new ReportRepeatRegionResult(region.regionKey(), rows, results(groups), regionAggregates);
    }

    private Map<String, ReportExpression.Aggregate> aggregateExpressions(Map<String, ReportExpression> expressions) {
        LinkedHashMap<String, ReportExpression.Aggregate> aggregates = new LinkedHashMap<>();
        for (Map.Entry<String, ReportExpression> entry : expressions.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "item expression key");
            ReportExpression expression = Objects.requireNonNull(entry.getValue(), "item expression");
            if (expression instanceof ReportExpression.Aggregate aggregate) {
                aggregates.put(entry.getKey(), aggregate);
            }
        }
        return aggregates;
    }

    private void validateAggregateScopes(ReportRepeatRegion region,
                                         Map<String, ReportExpression.Aggregate> aggregateExpressions) {
        for (ReportExpression.Aggregate aggregate : aggregateExpressions.values()) {
            if (aggregate.scope() == ReportAggregateScope.CURRENT_GROUP && region.groupByField() == null) {
                throw new ReportFormulaException("RepeatRegion " + region.regionKey()
                        + " has CURRENT_GROUP aggregate without groupByField");
            }
            if (aggregate.scope() == ReportAggregateScope.DATASET) {
                throw new ReportFormulaException("RepeatRegion " + region.regionKey()
                        + " cannot evaluate DATASET aggregate without dataset context");
            }
        }
    }

    private Map<String, ReportExpression.Aggregate> aggregateExpressionsWithScope(
            Map<String, ReportExpression.Aggregate> aggregateExpressions, ReportAggregateScope scope) {
        LinkedHashMap<String, ReportExpression.Aggregate> filtered = new LinkedHashMap<>();
        for (Map.Entry<String, ReportExpression.Aggregate> entry : aggregateExpressions.entrySet()) {
            if (entry.getValue().scope() == scope) {
                filtered.put(entry.getKey(), entry.getValue());
            }
        }
        return filtered;
    }

    private Map<String, ReportAggregateEvaluator.Accumulator> accumulators(
            Map<String, ReportExpression.Aggregate> aggregateExpressions) {
        LinkedHashMap<String, ReportAggregateEvaluator.Accumulator> values = new LinkedHashMap<>();
        aggregateExpressions.forEach((key, expression) -> values.put(key, aggregateEvaluator.accumulator(expression.operation())));
        return values;
    }

    private List<ReportRepeatGroupResult> results(LinkedHashMap<ReportScalar, GroupAccumulator> groups) {
        List<ReportRepeatGroupResult> results = new ArrayList<>();
        for (GroupAccumulator group : groups.values()) {
            results.add(new ReportRepeatGroupResult(group.groupValue, group.rows, group.aggregateResults));
        }
        return results;
    }

    private Map<String, ReportScalar> aggregates(Map<String, ReportAggregateEvaluator.Accumulator> values,
                                                  ReportCancellationProbe cancellationProbe) {
        LinkedHashMap<String, ReportScalar> aggregates = new LinkedHashMap<>();
        for (Map.Entry<String, ReportAggregateEvaluator.Accumulator> entry : values.entrySet()) {
            cancellationProbe.checkCancelled();
            aggregates.put(entry.getKey(), entry.getValue().result());
        }
        return aggregates;
    }

    private record RowAccumulator(int rowIndex, ReportScalar rowKey, ReportRow currentRow, GroupAccumulator group) {
    }

    private static final class GroupAccumulator {

        private final ReportScalar groupValue;
        private final List<ReportRepeatRowResult> rows = new ArrayList<>();
        private final Map<String, ReportAggregateEvaluator.Accumulator> aggregateValues;
        private final LinkedHashMap<String, ReportScalar> aggregateResults = new LinkedHashMap<>();

        private GroupAccumulator(ReportScalar groupValue, Map<String, ReportAggregateEvaluator.Accumulator> aggregateValues) {
            this.groupValue = groupValue;
            this.aggregateValues = aggregateValues;
        }
    }
}
