package io.saasforge.reporting.application.execution;

import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetExecutionReference;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.NoopReportingMetrics;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.execution.ReportLookupIndex;
import io.saasforge.reporting.domain.execution.ReportNodeValue;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportEvaluationContext;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportLookupResolver;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.plan.ReportPlanNode;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class ReportPlanExecutor {

    private final ReportBiReadPort biReadPort;
    private final ReportExpressionEvaluator expressions;
    private final ReportRepeatRegionEvaluator regions;
    private final ReportAggregateEvaluator aggregates;
    private final ExecutorService datasets;
    private final Clock clock;
    private final ReportLookupIndexBuilder indexes;
    private final ReportTableOrderer orderer;
    private final ReportSlotAssembler slots;
    private final ReportingMetrics metrics;

    public ReportPlanExecutor(ReportBiReadPort biReadPort, ReportExpressionEvaluator expressions,
                              ReportRepeatRegionEvaluator regions, ReportAggregateEvaluator aggregates,
                              ExecutorService datasets, Clock clock) {
        this(biReadPort, expressions, regions, aggregates, datasets, clock,
                new ReportLookupIndexBuilder(), new ReportTableOrderer(), new ReportSlotAssembler(),
                new NoopReportingMetrics());
    }

    public ReportPlanExecutor(ReportBiReadPort biReadPort, ReportExpressionEvaluator expressions,
                              ReportRepeatRegionEvaluator regions, ReportAggregateEvaluator aggregates,
                              ExecutorService datasets, Clock clock, ReportingMetrics metrics) {
        this(biReadPort, expressions, regions, aggregates, datasets, clock,
                new ReportLookupIndexBuilder(), new ReportTableOrderer(), new ReportSlotAssembler(), metrics);
    }

    public ReportPlanExecutor(ReportBiReadPort biReadPort, ReportExpressionEvaluator expressions,
                              ReportRepeatRegionEvaluator regions, ReportAggregateEvaluator aggregates,
                              ExecutorService datasets, Clock clock, ReportLookupIndexBuilder indexes,
                              ReportTableOrderer orderer, ReportSlotAssembler slots) {
        this(biReadPort, expressions, regions, aggregates, datasets, clock, indexes, orderer, slots,
                new NoopReportingMetrics());
    }

    public ReportPlanExecutor(ReportBiReadPort biReadPort, ReportExpressionEvaluator expressions,
                              ReportRepeatRegionEvaluator regions, ReportAggregateEvaluator aggregates,
                              ExecutorService datasets, Clock clock, ReportLookupIndexBuilder indexes,
                              ReportTableOrderer orderer, ReportSlotAssembler slots, ReportingMetrics metrics) {
        this.biReadPort = biReadPort;
        this.expressions = Objects.requireNonNull(expressions, "expressions");
        this.regions = Objects.requireNonNull(regions, "regions");
        this.aggregates = Objects.requireNonNull(aggregates, "aggregates");
        this.datasets = Objects.requireNonNull(datasets, "datasets");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.indexes = Objects.requireNonNull(indexes, "indexes");
        this.orderer = Objects.requireNonNull(orderer, "orderer");
        this.slots = Objects.requireNonNull(slots, "slots");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public ReportComputationResult execute(SecurityContext context, CompiledReportPlan plan,
                                           Map<String, ReportScalar> parameters, ReportRunContext run,
                                           ReportExecutionLimits limits, ReportCancellationProbe cancellation) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(cancellation, "cancellation");

        Instant deadline = clock.instant().plus(limits.deadline());
        ReportCancellationProbe boundedCancellation = deadlineProbe(cancellation, deadline);
        LinkedHashMap<String, ReportNodeValue> values = new LinkedHashMap<>();
        LinkedHashMap<String, String> stamps = new LinkedHashMap<>();
        ReportDefinitionPayload definition = definitionNeeded(plan)
                ? new ReportCanonicalJson().readDefinition(plan.canonicalDefinition())
                : null;
        try {
            for (ReportPlanLayer layer : plan.layers()) {
                check(boundedCancellation);
                executeDatasetNodes(context, plan, layer, definition, parameters, values, run, limits,
                        boundedCancellation, deadline, stamps);
                executeNonDatasetNodes(plan, layer, definition, parameters, values, run, limits,
                        boundedCancellation);
                check(boundedCancellation);
                if (totalRows(values) > limits.maximumRepeatRows()) {
                    throw new ReportExecutionFailure("REPORT_REPEAT_ROW_LIMIT", "repeat row limit exceeded");
                }
            }

            LinkedHashMap<String, ReportScalar> cells = new LinkedHashMap<>();
            LinkedHashMap<String, ReportRepeatRegionResult> regionResults = new LinkedHashMap<>();
            LinkedHashMap<String, ReportSlotResult> slotResults = new LinkedHashMap<>();
            check(boundedCancellation);
            values.forEach((key, value) -> {
                if (value instanceof ReportNodeValue.ScalarValue scalar && key.startsWith("cell:")) {
                    cells.put(key.substring(5), scalar.value());
                }
                if (value instanceof ReportNodeValue.RegionValue region) {
                    regionResults.put(region.value().regionKey(), region.value());
                }
                if (value instanceof ReportNodeValue.SlotValue slot) {
                    slotResults.put(slot.value().slotKey(), slot.value());
                }
            });
            if (limits.formal() && containsError(values.values())) {
                throw new ReportExecutionFailure("REPORT_FORMULA_ERROR", "formal report contains formula errors");
            }
            long calculatedCells = cells.size() + regionResults.values().stream()
                    .flatMap(region -> region.rows().stream())
                    .mapToLong(row -> row.calculatedCells().size()).sum();
            long groupCount = regionResults.values().stream().mapToLong(region -> region.groups().size()).sum();
            metric(() -> metrics.resources(ReportingMetrics.Resource.CALCULATED_CELLS, calculatedCells));
            metric(() -> metrics.resources(ReportingMetrics.Resource.GROUPS, groupCount));
            return new ReportComputationResult(cells, regionResults, slotResults, stamps, run.executionInstant(),
                    clock.instant());
        } catch (ReportExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            Optional<String> biFailure = ReportBiFailureClassifier.classify(failure);
            if (biFailure.isPresent()) {
                throw new ReportExecutionFailure(biFailure.orElseThrow(), biFailure.orElseThrow(), failure);
            }
            throw new ReportExecutionFailure("REPORT_EXECUTION_FAILED", failure.getMessage(), failure);
        }
    }

    private void executeDatasetNodes(SecurityContext context, CompiledReportPlan plan, ReportPlanLayer layer,
                                     ReportDefinitionPayload definition, Map<String, ReportScalar> parameters,
                                     LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                     ReportExecutionLimits limits, ReportCancellationProbe cancellation,
                                     Instant deadline, LinkedHashMap<String, String> stamps) {
        CompletionService<DatasetValue> completion = new ExecutorCompletionService<>(datasets);
        List<Future<DatasetValue>> futures = new ArrayList<>();
        LinkedHashMap<String, ReportPlanNode.DatasetNode> datasetNodes = new LinkedHashMap<>();
        for (String key : layer.nodeKeys()) {
            ReportPlanNode node = plan.nodes().get(key);
            if (node instanceof ReportPlanNode.DatasetNode dataset) {
                check(cancellation);
                datasetNodes.put(dataset.nodeKey(), dataset);
                futures.add(completion.submit(() -> load(context, dataset, definition, parameters, values, run,
                        limits, cancellation)));
            }
        }
        if (futures.isEmpty()) {
            return;
        }

        LinkedHashMap<String, DatasetValue> completed = new LinkedHashMap<>();
        int remaining = futures.size();
        while (remaining > 0) {
            Future<DatasetValue> future = pollCompletedDataset(completion, deadline, futures);
            DatasetValue value = completedDatasetValue(future, futures);
            completed.put(value.nodeKey(), value);
            remaining--;
        }
        for (String key : layer.nodeKeys()) {
            if (datasetNodes.containsKey(key)) {
                DatasetValue dataset = completed.get(key);
                values.put(dataset.nodeKey(), new ReportNodeValue.TableValue(dataset.table()));
                stamps.put(dataset.datasetKey(), dataset.stamp());
            }
        }
    }

    private Future<DatasetValue> pollCompletedDataset(CompletionService<DatasetValue> completion, Instant deadline,
                                                      List<Future<DatasetValue>> futures) {
        long remainingMillis = Duration.between(clock.instant(), deadline).toMillis();
        if (remainingMillis <= 0) {
            cancelAll(futures);
            throw timeout();
        }
        try {
            Future<DatasetValue> completed = completion.poll(remainingMillis, TimeUnit.MILLISECONDS);
            if (completed == null) {
                cancelAll(futures);
                throw timeout();
            }
            return completed;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            cancelAll(futures);
            throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", exception.getMessage(), exception);
        }
    }

    private DatasetValue completedDatasetValue(Future<DatasetValue> future, List<Future<DatasetValue>> futures) {
        try {
            return future.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            cancelAll(futures);
            throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", exception.getMessage(), exception);
        } catch (ExecutionException exception) {
            cancelAll(futures);
            Throwable cause = exception.getCause();
            if (cause instanceof ReportExecutionFailure failure) {
                throw failure;
            }
            Optional<String> biFailure = ReportBiFailureClassifier.classify(cause);
            if (biFailure.isPresent()) {
                throw new ReportExecutionFailure(biFailure.orElseThrow(), biFailure.orElseThrow(), cause);
            }
            throw new ReportExecutionFailure("REPORT_DATASET_FAILED", "dataset execution failed", cause);
        } catch (CancellationException exception) {
            cancelAll(futures);
            throw new ReportExecutionFailure("REPORT_DATASET_FAILED", "dataset execution was cancelled", exception);
        }
    }

    private static void cancelAll(List<? extends Future<?>> futures) {
        for (Future<?> future : futures) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private void executeNonDatasetNodes(CompiledReportPlan plan, ReportPlanLayer layer,
                                        ReportDefinitionPayload definition, Map<String, ReportScalar> parameters,
                                        LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                        ReportExecutionLimits limits, ReportCancellationProbe cancellation) {
        for (String key : layer.nodeKeys().stream().sorted().toList()) {
            ReportPlanNode node = plan.nodes().get(key);
            if (!(node instanceof ReportPlanNode.DatasetNode)) {
                check(cancellation);
                if (isRowContextOnlyNode(plan, definition, node)) {
                    continue;
                }
                Instant startedAt = clock.instant();
                try {
                    values.put(key, evaluate(plan, node, definition, parameters, values, run, limits, cancellation));
                } finally {
                    nodeDuration(node, startedAt);
                    stageDuration(ReportingMetrics.Stage.COMPUTE, startedAt);
                }
            }
        }
    }

    private DatasetValue load(SecurityContext context, ReportPlanNode.DatasetNode node,
                              ReportDefinitionPayload definition, Map<String, ReportScalar> parameters,
                              Map<String, ReportNodeValue> values, ReportRunContext run,
                              ReportExecutionLimits limits, ReportCancellationProbe cancellation) {
        Instant startedAt = clock.instant();
        try {
            check(cancellation);
            if (biReadPort == null || definition == null) {
                throw new ReportExecutionFailure("REPORT_DATASET_UNAVAILABLE",
                        "dataset execution requires a report definition and BI port");
            }
            ReportDatasetBinding binding = definition.datasets().stream()
                    .filter(item -> item.datasetKey().equals(node.datasetKey()))
                    .findFirst()
                    .orElseThrow(() -> new ReportExecutionFailure("REPORT_DATASET_MISSING",
                            "missing dataset binding: " + node.datasetKey()));
            Map<String, BiScalar> bound = new LinkedHashMap<>();
            for (Map.Entry<String, ReportExpression> entry : binding.parameterBindings().entrySet()) {
                bound.put(entry.getKey(), bi(value(expressions.evaluate(entry.getValue(),
                        evaluation(parameters, values, run)))));
            }
            Instant queryStartedAt = clock.instant();
            ReportDatasetLoadResult loaded;
            try {
                var datasetContext = ReportDatasetExecutionReference.forDataset(context, node.datasetVersionId());
                loaded = biReadPort.loadPinnedDataset(datasetContext, new ReportDatasetLoadRequest(
                        node.datasetVersionId(), bound, limits.forceRefreshDatasets(),
                        Math.min(binding.maximumRows(), limits.maximumDatasetRows()), run.routeBindingId()));
            } finally {
                stageDuration(ReportingMetrics.Stage.QUERY, queryStartedAt);
                metric(() -> metrics.resources(ReportingMetrics.Resource.DATASETS, 1));
            }
            metric(() -> metrics.datasetRows(loaded.table().rows().size()));
            if (loaded.table().rows().size() > Math.min(binding.maximumRows(), limits.maximumDatasetRows())) {
                throw new ReportExecutionFailure("REPORT_DATASET_ROW_LIMIT",
                        "dataset row limit exceeded: " + node.datasetKey());
            }
            boolean terminalKeyUnique = !binding.orderBy().isEmpty()
                    && binding.uniqueLookupFields().contains(binding.orderBy().getLast().fieldKey());
            Instant computeStartedAt = clock.instant();
            ReportTable ordered;
            try {
                ordered = orderer.order(loaded.table(), binding.orderBy(), terminalKeyUnique, cancellation);
            } finally {
                stageDuration(ReportingMetrics.Stage.COMPUTE, computeStartedAt);
            }
            return new DatasetValue(node.nodeKey(), node.datasetKey(), ordered, loaded.executionStamp());
        } finally {
            nodeDuration(node, startedAt);
        }
    }

    private void nodeDuration(ReportPlanNode node, Instant startedAt) {
        Duration duration = nonNegativeDuration(startedAt, clock.instant());
        metric(() -> metrics.nodeDuration(node.nodeType(), duration));
    }

    private void stageDuration(ReportingMetrics.Stage stage, Instant startedAt) {
        Duration duration = nonNegativeDuration(startedAt, clock.instant());
        metric(() -> metrics.stageDuration(stage, duration));
    }

    private static Duration nonNegativeDuration(Instant startedAt, Instant completedAt) {
        return completedAt.isBefore(startedAt) ? Duration.ZERO : Duration.between(startedAt, completedAt);
    }

    private static void metric(Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException ignored) {
            // Metrics cannot alter report computation.
        }
    }

    private ReportNodeValue evaluate(CompiledReportPlan plan, ReportPlanNode node, ReportDefinitionPayload definition,
                                     Map<String, ReportScalar> parameters,
                                     LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                     ReportExecutionLimits limits, ReportCancellationProbe cancellation) {
        return switch (node) {
            case ReportPlanNode.ParameterNode parameter -> new ReportNodeValue.ScalarValue(
                    parameter(parameters, parameter));
            case ReportPlanNode.LookupIndexNode index -> new ReportNodeValue.LookupValue(indexes.build(
                    table(values, "dataset:" + index.datasetKey()), index.keyField(), index.valueField(),
                    cancellation));
            case ReportPlanNode.AggregateNode aggregate -> new ReportNodeValue.ScalarValue(
                    aggregate(aggregate, parameters, values, run, cancellation));
            case ReportPlanNode.FormulaNode formula -> new ReportNodeValue.ScalarValue(expressions.evaluate(
                    formula.expression(), evaluation(parameters, values, run)));
            case ReportPlanNode.RowMapNode rowMap -> new ReportNodeValue.RegionValue(region(rowMap, definition,
                    plan, parameters, values, run, limits, cancellation));
            case ReportPlanNode.SlotNode slot -> new ReportNodeValue.SlotValue(slots.assemble(
                    slot(definition, slot.slotKey()), definition, values));
            case ReportPlanNode.DatasetNode ignored -> throw new IllegalStateException("dataset node was not submitted");
        };
    }

    private ReportRepeatRegionResult region(ReportPlanNode.RowMapNode node, ReportDefinitionPayload definition,
                                            CompiledReportPlan plan,
                                            Map<String, ReportScalar> parameters,
                                            LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                            ReportExecutionLimits limits, ReportCancellationProbe cancellation) {
        RegionLocation location = regionLocation(definition, node.regionKey());
        LinkedHashMap<String, ReportExpression> formulas = itemBandFormulaExpressions(plan, location);
        ReportTable table = table(values, "dataset:" + node.datasetKey());
        int maximumRows = Math.min(location.region().maximumRows(), limits.maximumRepeatRows());
        if (node.rowFilter() == null && table.rows().size() > maximumRows) {
            throw new ReportExecutionFailure("REPORT_REPEAT_ROW_LIMIT", "repeat row limit exceeded");
        }
        try {
            return regions.evaluate(location.region(), table, formulas, evaluation(parameters, values, run),
                    maximumRows, () -> check(cancellation), node.rowFilter(), location.sheet().cells().stream()
                            .filter(cell -> location.region().isGroupBandRow(cell.position().rowIndex())
                                    && location.region().containsColumn(cell.position().columnIndex()))
                            .map(ReportCellDefinition::cellKey).collect(java.util.stream.Collectors.toSet()));
        } catch (ReportExecutionFailure failure) {
            throw failure;
        } catch (ReportFormulaException exception) {
            throw new ReportExecutionFailure("REPORT_ROW_MAP_FAILED", exception.getMessage(), exception);
        }
    }

    private ReportScalar aggregate(ReportPlanNode.AggregateNode node, Map<String, ReportScalar> parameters,
                                   LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                   ReportCancellationProbe cancellation) {
        if (node.scope() == ReportAggregateScope.DATASET) {
            return aggregateRows(node, parameters, values, run,
                    table(values, "dataset:" + requiredDatasetKey(node)).rows(), cancellation);
        }
        if (node.scope() == ReportAggregateScope.CURRENT_REGION) {
            ReportRepeatRegionResult region = regionValue(values, requiredRegionKey(node));
            return aggregateRows(node, parameters, values, run, sourceRows(region.rows()), cancellation);
        }
        if (node.scope() == ReportAggregateScope.CURRENT_GROUP) {
            return aggregateCurrentGroup(node, parameters, values, run, cancellation);
        }
        throw new ReportExecutionFailure("REPORT_AGGREGATE_SCOPE", "unsupported aggregate scope: " + node.scope());
    }

    private ReportScalar aggregateCurrentGroup(ReportPlanNode.AggregateNode node,
                                               Map<String, ReportScalar> parameters,
                                               LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                               ReportCancellationProbe cancellation) {
        ReportRepeatRegionResult region = regionValue(values, requiredRegionKey(node));
        if (region.groups().size() != 1) {
            throw new ReportExecutionFailure("REPORT_AGGREGATE_SCOPE",
                    "CURRENT_GROUP scalar aggregate requires a single encoded group context: " + node.nodeKey());
        }
        ReportRepeatGroupResult group = region.groups().getFirst();
        ReportScalar precomputed = group.aggregates().get(node.nodeKey());
        if (precomputed == null && node.nodeKey().startsWith("cell:")) {
            precomputed = group.aggregates().get(node.nodeKey().substring(5));
        }
        if (precomputed != null) {
            return precomputed;
        }
        return aggregateRows(node, parameters, values, run, sourceRows(group.rows()), cancellation);
    }

    private static boolean isRowContextOnlyNode(CompiledReportPlan plan, ReportDefinitionPayload definition,
                                                ReportPlanNode node) {
        if (definition == null) {
            return false;
        }
        if (node instanceof ReportPlanNode.FormulaNode formula) {
            return isItemBandFormula(definition, formula.cellKey());
        }
        return node instanceof ReportPlanNode.AggregateNode aggregate
                && aggregate.scope() == ReportAggregateScope.CURRENT_GROUP
                && isReferencedByItemBandFormula(plan, definition, aggregate.nodeKey());
    }

    private static boolean isReferencedByItemBandFormula(CompiledReportPlan plan, ReportDefinitionPayload definition,
                                                         String nodeKey) {
        for (ReportPlanNode candidate : plan.nodes().values()) {
            if (candidate instanceof ReportPlanNode.FormulaNode formula
                    && isItemBandFormula(definition, formula.cellKey())
                    && containsNodeRef(formula.expression(), nodeKey)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsNodeRef(ReportExpression expression, String nodeKey) {
        return switch (expression) {
            case ReportExpression.NodeRef ref -> ref.nodeKey().equals(nodeKey);
            case ReportExpression.Unary unary -> containsNodeRef(unary.operand(), nodeKey);
            case ReportExpression.Binary binary -> containsNodeRef(binary.left(), nodeKey)
                    || containsNodeRef(binary.right(), nodeKey);
            case ReportExpression.FunctionCall call -> call.arguments().stream()
                    .anyMatch(argument -> containsNodeRef(argument, nodeKey));
            case ReportExpression.Conditional conditional -> containsNodeRef(conditional.condition(), nodeKey)
                    || containsNodeRef(conditional.whenTrue(), nodeKey)
                    || containsNodeRef(conditional.whenFalse(), nodeKey);
            case ReportExpression.IndexedLookup lookup -> containsNodeRef(lookup.key(), nodeKey)
                    || (lookup.defaultValue() != null && containsNodeRef(lookup.defaultValue(), nodeKey));
            case ReportExpression.Aggregate aggregate -> containsNodeRef(aggregate.expression(), nodeKey);
            case ReportExpression.Lookup lookup -> containsNodeRef(lookup.key(), nodeKey)
                    || (lookup.defaultValue() != null && containsNodeRef(lookup.defaultValue(), nodeKey));
            case ReportExpression.Literal ignored -> false;
            case ReportExpression.ParameterRef ignored -> false;
            case ReportExpression.CellRef ignored -> false;
            case ReportExpression.RowFieldRef ignored -> false;
            case ReportExpression.DatasetFieldRef ignored -> false;
            case ReportExpression.MetricRef ignored -> false;
        };
    }

    private static boolean isItemBandFormula(ReportDefinitionPayload definition, String cellKey) {
        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            for (ReportCellDefinition cell : sheet.cells()) {
                if (cell.cellKey().equals(cellKey) && cell.kind() == ReportCellKind.FORMULA) {
                    return sheet.repeatRegions().stream()
                            .anyMatch(region -> isInRepeatedBand(cell, sheet.sheetKey(), region));
                }
            }
        }
        return false;
    }

    private static LinkedHashMap<String, ReportExpression> itemBandFormulaExpressions(
            CompiledReportPlan plan, RegionLocation location) {
        Map<String, ReportCellDefinition> itemCells = new LinkedHashMap<>();
        location.sheet().cells().stream()
                .filter(cell -> cell.kind() == ReportCellKind.FORMULA)
                .filter(cell -> isInRepeatedBand(cell, location.sheet().sheetKey(), location.region()))
                .forEach(cell -> itemCells.put(cell.cellKey(), cell));
        LinkedHashMap<String, ReportExpression> expressions = new LinkedHashMap<>();
        for (ReportPlanLayer layer : plan.layers()) {
            for (String nodeKey : layer.nodeKeys().stream().sorted().toList()) {
                if (!(plan.nodes().get(nodeKey) instanceof ReportPlanNode.FormulaNode formula)
                        || !itemCells.containsKey(formula.cellKey())) {
                    continue;
                }
                addItemBandExpression(expressions, formula, plan, location.region());
            }
        }
        for (String cellKey : itemCells.keySet()) {
            if (!expressions.containsKey(cellKey)) {
                throw new ReportExecutionFailure("REPORT_ROW_MAP_FORMULA_MISSING",
                        "missing compiled row formula: " + cellKey);
            }
        }
        return expressions;
    }

    private static void addItemBandExpression(
            LinkedHashMap<String, ReportExpression> expressions,
            ReportPlanNode.FormulaNode formula,
            CompiledReportPlan plan,
            ReportRepeatRegion region
    ) {
        if (formula.expression() instanceof ReportExpression.NodeRef ref) {
            ReportPlanNode.AggregateNode aggregate = aggregateFor(ref, plan, region);
            if (aggregate != null) {
                expressions.put(formula.cellKey(), aggregateExpression(aggregate));
                return;
            }
        }
        LinkedHashMap<String, ReportExpression.Aggregate> aggregateBindings = new LinkedHashMap<>();
        ReportExpression rewritten = rowMapExpression(
                formula.expression(), plan, region, aggregateBindings);
        aggregateBindings.forEach(expressions::putIfAbsent);
        expressions.put(formula.cellKey(), rewritten);
    }

    private static ReportExpression rowMapExpression(ReportExpression expression, CompiledReportPlan plan,
                                                     ReportRepeatRegion region,
                                                     Map<String, ReportExpression.Aggregate> aggregateBindings) {
        return switch (expression) {
            case ReportExpression.NodeRef ref -> {
                ReportPlanNode.AggregateNode aggregate = aggregateFor(ref, plan, region);
                if (aggregate != null) {
                    aggregateBindings.putIfAbsent(aggregate.nodeKey(), aggregateExpression(aggregate));
                }
                yield expression;
            }
            case ReportExpression.Unary unary -> new ReportExpression.Unary(unary.operator(),
                    rowMapExpression(unary.operand(), plan, region, aggregateBindings));
            case ReportExpression.Binary binary -> new ReportExpression.Binary(binary.operator(),
                    rowMapExpression(binary.left(), plan, region, aggregateBindings),
                    rowMapExpression(binary.right(), plan, region, aggregateBindings));
            case ReportExpression.FunctionCall call -> new ReportExpression.FunctionCall(call.functionKey(),
                    call.arguments().stream()
                            .map(argument -> rowMapExpression(argument, plan, region, aggregateBindings))
                            .toList());
            case ReportExpression.Conditional conditional -> new ReportExpression.Conditional(
                    rowMapExpression(conditional.condition(), plan, region, aggregateBindings),
                    rowMapExpression(conditional.whenTrue(), plan, region, aggregateBindings),
                    rowMapExpression(conditional.whenFalse(), plan, region, aggregateBindings));
            case ReportExpression.IndexedLookup lookup -> new ReportExpression.IndexedLookup(
                    lookup.indexKey(), rowMapExpression(lookup.key(), plan, region, aggregateBindings),
                    lookup.defaultValue() == null ? null
                            : rowMapExpression(lookup.defaultValue(), plan, region, aggregateBindings));
            case ReportExpression.Lookup lookup -> new ReportExpression.Lookup(lookup.datasetKey(),
                    lookup.keyField(), lookup.valueField(),
                    rowMapExpression(lookup.key(), plan, region, aggregateBindings),
                    lookup.defaultValue() == null ? null
                            : rowMapExpression(lookup.defaultValue(), plan, region, aggregateBindings));
            case ReportExpression.Aggregate aggregate -> new ReportExpression.Aggregate(aggregate.operation(),
                    aggregate.scope(), rowMapExpression(aggregate.expression(), plan, region, aggregateBindings));
            case ReportExpression.Literal ignored -> expression;
            case ReportExpression.ParameterRef ignored -> expression;
            case ReportExpression.CellRef ignored -> expression;
            case ReportExpression.RowFieldRef ignored -> expression;
            case ReportExpression.DatasetFieldRef ignored -> expression;
            case ReportExpression.MetricRef ignored -> expression;
        };
    }

    private static ReportPlanNode.AggregateNode aggregateFor(ReportExpression.NodeRef ref, CompiledReportPlan plan,
                                                             ReportRepeatRegion region) {
        if (plan.nodes().get(ref.nodeKey()) instanceof ReportPlanNode.AggregateNode aggregate
                && aggregate.scope() != ReportAggregateScope.DATASET
                && region.regionKey().equals(aggregate.regionKey())) {
            return aggregate;
        }
        return null;
    }

    private static ReportExpression.Aggregate aggregateExpression(ReportPlanNode.AggregateNode aggregate) {
        return new ReportExpression.Aggregate(aggregate.operation(), aggregate.scope(), aggregate.expression());
    }

    private static boolean isInRepeatedBand(ReportCellDefinition cell, String sheetKey, ReportRepeatRegion region) {
        int row = cell.position().rowIndex();
        return cell.position().sheetKey().equals(sheetKey)
                && ((row >= region.itemBand().startRowIndex() && row <= region.itemBand().endRowIndex())
                    || region.isGroupBandRow(row))
                && region.containsColumn(cell.position().columnIndex());
    }

    private static RegionLocation regionLocation(ReportDefinitionPayload definition, String regionKey) {
        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            for (ReportRepeatRegion region : sheet.repeatRegions()) {
                if (region.regionKey().equals(regionKey)) {
                    return new RegionLocation(sheet, region);
                }
            }
        }
        throw new ReportExecutionFailure("REPORT_REGION_MISSING", "missing region: " + regionKey);
    }

    private ReportScalar aggregateRows(ReportPlanNode.AggregateNode node, Map<String, ReportScalar> parameters,
                                       LinkedHashMap<String, ReportNodeValue> values, ReportRunContext run,
                                       Iterable<ReportRow> rows, ReportCancellationProbe cancellation) {
        check(cancellation);
        ReportAggregateEvaluator.Accumulator accumulator = aggregates.accumulator(node.operation());
        ReportEvaluationContext context = evaluation(parameters, values, run);
        // Compiled metric aggregates retain their dataset-qualified source field. Resolve it only
        // against this aggregate's dataset, without rewriting the immutable stored plan or digest.
        ReportExpression source = node.expression();
        if (node.scope() == ReportAggregateScope.DATASET && source instanceof ReportExpression.DatasetFieldRef field
                && Objects.equals(node.datasetKey(), field.datasetKey())) {
            source = new ReportExpression.RowFieldRef(field.fieldKey());
        }
        int rowCount = 0;
        for (ReportRow row : rows) {
            accumulator.add(expressions.evaluate(source, context.withCurrentRow(row)));
            if (++rowCount % 256 == 0) {
                check(cancellation);
            }
        }
        check(cancellation);
        return accumulator.result();
    }

    private static String requiredDatasetKey(ReportPlanNode.AggregateNode node) {
        if (node.datasetKey() == null) {
            throw new ReportExecutionFailure("REPORT_AGGREGATE_SCOPE",
                    "DATASET aggregate requires datasetKey: " + node.nodeKey());
        }
        return node.datasetKey();
    }

    private static String requiredRegionKey(ReportPlanNode.AggregateNode node) {
        if (node.regionKey() == null) {
            throw new ReportExecutionFailure("REPORT_AGGREGATE_SCOPE",
                    "region aggregate requires regionKey: " + node.nodeKey());
        }
        return node.regionKey();
    }

    private static Iterable<ReportRow> sourceRows(List<ReportRepeatRowResult> rows) {
        return () -> rows.stream().map(row -> new ReportRow(row.sourceValues())).iterator();
    }

    private static ReportScalar parameter(Map<String, ReportScalar> parameters, ReportPlanNode.ParameterNode node) {
        ReportScalar value = parameters.get(node.parameterKey());
        if (value == null) {
            throw new ReportExecutionFailure("REPORT_PARAMETER_REQUIRED",
                    "missing parameter: " + node.parameterKey());
        }
        if (value instanceof ReportScalar.NullValue) {
            return value;
        }
        if (value.type() != node.valueType()) {
            throw new ReportExecutionFailure("REPORT_PARAMETER_TYPE",
                    "parameter type mismatch: " + node.parameterKey());
        }
        return value;
    }

    private static boolean definitionNeeded(CompiledReportPlan plan) {
        return plan.nodes().values().stream()
                .anyMatch(node -> !(node instanceof ReportPlanNode.ParameterNode
                        || node instanceof ReportPlanNode.FormulaNode
                        || node instanceof ReportPlanNode.AggregateNode));
    }

    private static ReportResultSlot slot(ReportDefinitionPayload definition, String key) {
        if (definition == null) {
            throw new ReportExecutionFailure("REPORT_SLOT_MISSING", "slot requires report definition");
        }
        return definition.resultSlots().stream()
                .filter(slot -> slot.slotKey().equals(key))
                .findFirst()
                .orElseThrow(() -> new ReportExecutionFailure("REPORT_SLOT_MISSING", "missing slot: " + key));
    }

    private static ReportTable table(Map<String, ReportNodeValue> values, String key) {
        ReportNodeValue value = values.get(key);
        if (value instanceof ReportNodeValue.TableValue table) {
            return table.value();
        }
        throw new ReportExecutionFailure("REPORT_DATASET_MISSING", "missing dataset value: " + key);
    }

    private static ReportRepeatRegionResult regionValue(Map<String, ReportNodeValue> values, String regionKey) {
        ReportNodeValue value = values.get("rowmap:" + regionKey);
        if (value instanceof ReportNodeValue.RegionValue region) {
            return region.value();
        }
        throw new ReportExecutionFailure("REPORT_REGION_MISSING", "missing region value: " + regionKey);
    }

    private static ReportEvaluationContext evaluation(Map<String, ReportScalar> parameters,
                                                      Map<String, ReportNodeValue> values, ReportRunContext run) {
        return evaluation(parameters, values, run, new ReportRow(Map.of()));
    }

    private static ReportEvaluationContext evaluation(Map<String, ReportScalar> parameters,
                                                      Map<String, ReportNodeValue> values, ReportRunContext run,
                                                      ReportRow row) {
        LinkedHashMap<String, ReportScalar> cells = new LinkedHashMap<>();
        LinkedHashMap<String, ReportScalar> nodes = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (value instanceof ReportNodeValue.ScalarValue scalar) {
                nodes.put(key, scalar.value());
                if (key.startsWith("cell:")) {
                    cells.put(key.substring(5), scalar.value());
                }
            }
        });
        ReportLookupResolver resolver = (key, lookup) -> {
            ReportNodeValue value = values.get(key);
            if (value instanceof ReportNodeValue.LookupValue index) {
                return index.value().resolve(lookup);
            }
            throw new ReportExecutionFailure("REPORT_LOOKUP_MISSING", "missing lookup index: " + key);
        };
        return new ReportEvaluationContext(parameters, cells, row, nodes, resolver, run.executionInstant(),
                run.zoneId(), run.locale());
    }

    private static BiScalar bi(ReportScalar value) {
        return switch (value) {
            case ReportScalar.NullValue ignored -> new BiScalar(BiScalarType.NULL, null);
            case ReportScalar.NumberValue number -> new BiScalar(BiScalarType.DECIMAL, number.value());
            case ReportScalar.TextValue text -> new BiScalar(BiScalarType.STRING, text.value());
            case ReportScalar.BooleanValue bool -> new BiScalar(BiScalarType.BOOLEAN, bool.value());
            case ReportScalar.DateValue date -> new BiScalar(BiScalarType.DATE, date.value());
            case ReportScalar.DateTimeValue instant -> new BiScalar(BiScalarType.INSTANT, instant.value());
            case ReportScalar.ErrorValue error -> throw new ReportExecutionFailure("REPORT_PARAMETER_ERROR",
                    error.message());
        };
    }

    private static ReportScalar value(ReportScalar value) {
        if (value instanceof ReportScalar.ErrorValue error) {
            throw new ReportExecutionFailure("REPORT_FORMULA_ERROR", error.message());
        }
        return value;
    }

    private static int totalRows(Map<String, ReportNodeValue> values) {
        return values.values().stream()
                .filter(ReportNodeValue.RegionValue.class::isInstance)
                .map(ReportNodeValue.RegionValue.class::cast)
                .mapToInt(value -> value.value().totalRows())
                .sum();
    }

    private static boolean containsError(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof ReportScalar.ErrorValue) {
            return true;
        }
        if (value instanceof ReportNodeValue.ScalarValue scalar) {
            return containsError(scalar.value());
        }
        if (value instanceof ReportNodeValue.TableValue table) {
            return containsError(table.value());
        }
        if (value instanceof ReportNodeValue.LookupValue lookup) {
            return containsError(lookup.value());
        }
        if (value instanceof ReportNodeValue.RegionValue region) {
            return containsError(region.value());
        }
        if (value instanceof ReportNodeValue.SlotValue slot) {
            return containsError(slot.value());
        }
        if (value instanceof ReportTable table) {
            return containsError(table.rows());
        }
        if (value instanceof ReportRow row) {
            return containsError(row.values());
        }
        if (value instanceof ReportLookupIndex lookup) {
            return containsError(lookup.values());
        }
        if (value instanceof ReportRepeatRegionResult region) {
            return containsError(region.rows()) || containsError(region.groups())
                    || containsError(region.regionAggregates());
        }
        if (value instanceof ReportRepeatGroupResult group) {
            return containsError(group.rows()) || containsError(group.aggregates());
        }
        if (value instanceof ReportRepeatRowResult row) {
            return containsError(row.rowKey()) || containsError(row.sourceValues())
                    || containsError(row.calculatedCells());
        }
        if (value instanceof ReportSlotResult slot) {
            return containsError(slot.value());
        }
        if (value instanceof ReportCellRangeSlotValue range) {
            return containsError(range.values());
        }
        if (value instanceof ReportChartSlotValue chart) {
            return containsError(chart.tableValue());
        }
        if (value instanceof Map<?, ?> map) {
            return map.values().stream().anyMatch(ReportPlanExecutor::containsError);
        }
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (containsError(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void check(ReportCancellationProbe cancellation) {
        try {
            cancellation.checkCancelled();
        } catch (ReportExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException exception) {
            throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", exception.getMessage(), exception);
        }
    }

    private ReportCancellationProbe deadlineProbe(
            ReportCancellationProbe cancellation,
            Instant deadline
    ) {
        return () -> {
            cancellation.checkCancelled();
            if (!clock.instant().isBefore(deadline)) {
                throw timeout();
            }
        };
    }

    private static ReportExecutionFailure timeout() {
        return new ReportExecutionFailure("REPORT_EXECUTION_TIMEOUT", "report execution timed out");
    }

    private record DatasetValue(String nodeKey, String datasetKey, ReportTable table, String stamp) {
    }

    private record RegionLocation(ReportSheetDefinition sheet, ReportRepeatRegion region) {
    }
}
