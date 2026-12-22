package io.saasforge.reporting.application.execution;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportChartSpec;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.execution.ReportNodeValue;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.plan.ReportPlanNode;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportPlanExecutorTest {

    @Test
    void pushesTheSmallerBindingAndRuntimeBudgetIntoTheBiQuery() {
        for (int bindingRows : List.of(2, 8000)) {
            ReportBiReadPort reads = mock(ReportBiReadPort.class);
            when(reads.loadPinnedDataset(any(), any())).thenAnswer(invocation -> {
                ReportDatasetLoadRequest request = invocation.getArgument(1);
                assertThat(request.maximumRows()).isEqualTo(Math.min(bindingRows, 5000));
                assertThat(request.routeBindingId()).isEqualTo(701L);
                return loaded(91L, salesRows("HK", "1"), "sales");
            });
            ReportDefinitionPayload definition = definition(List.of(new ReportDatasetBinding(
                            "sales", 91L, Map.of(), List.of("id", "region", "amount"),
                            List.of(), Set.of(), bindingRows)),
                    List.of(sheet(List.of(), List.of())), List.of());
            CompiledReportPlan plan = plan(definition, Map.of("dataset:sales",
                            new ReportPlanNode.DatasetNode("dataset:sales", "sales", 91L, List.of())),
                    List.of(new ReportPlanLayer(List.of("dataset:sales"))));
            try (var datasets = Executors.newSingleThreadExecutor()) {
                assertThat(executor(reads, datasets, Clock.systemUTC()).execute(context(), plan,
                        Map.of(), new ReportRunContext(Instant.EPOCH, ZoneId.of("UTC"), Locale.ROOT,
                                701L, 3L), limits(), () -> { }).datasetExecutionStamps())
                        .containsKey("sales");
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void formalAggregateDatasetUsesItsGovernedBindingInsteadOfRepeatOutputLimit(boolean compiledMetric) {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 91L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of())),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 91L, List.of()),
                "cell:total", new ReportPlanNode.AggregateNode(
                        "cell:total", ReportAggregateOperation.SUM,
                        ReportAggregateScope.DATASET, "sales", null,
                        compiledMetric ? new ReportExpression.DatasetFieldRef("sales", "amount") : new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:total"))));

        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportPlanExecutor executor = executor(bi(Map.of(
                    91L, loaded(91L, salesRows("HK", "1", "SG", "2"), "sales"))),
                    datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(
                    context(), plan, Map.of(), runContext(), formalLimitsWithRepeatMaximum(1),
                    () -> { });

            assertThat(result.cellValues()).containsEntry("total", ReportScalar.number("3"));
        }
    }

    @Test
    void formalRepeatRegionStillUsesRepeatOutputLimit() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 92L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of(region("sales_region", "sales", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 92L, List.of()),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode(
                        "rowmap:sales_region", "sales_region", "sales",
                        List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region"))));

        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportPlanExecutor executor = executor(bi(Map.of(
                    92L, loaded(92L, salesRows("HK", "1", "SG", "2"), "sales"))),
                    datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(
                    context(), plan, Map.of(), runContext(), formalLimitsWithRepeatMaximum(1),
                    () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_REPEAT_ROW_LIMIT");
        }
    }

    @Test
    void recordsDatasetRowsAndBoundedNodeTypes() {
        ReportingMetrics metrics = mock(ReportingMetrics.class);
        ReportBiReadPort biReadPort = bi(Map.of(
                401L, loaded(401L, chartTable(), "sales")));
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 401L, List.of("name", "amount"))),
                List.of(sheet(List.of(), List.of())),
                List.of());
        CompiledReportPlan plan = plan(definition,
                Map.of("dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 401L, List.of())),
                List.of(new ReportPlanLayer(List.of("dataset:sales"))));

        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator(BuiltInReportFunctions.createRegistry());
            ReportAggregateEvaluator aggregateEvaluator = new ReportAggregateEvaluator();
            ReportPlanExecutor executor = new ReportPlanExecutor(
                    biReadPort, evaluator,
                    new ReportRepeatRegionEvaluator(evaluator, aggregateEvaluator),
                    aggregateEvaluator, datasets, Clock.systemUTC(), metrics);

            executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            verify(metrics).datasetRows(1);
            verify(metrics).nodeDuration(
                    org.mockito.ArgumentMatchers.eq(ReportPlanNodeType.DATASET),
                    org.mockito.ArgumentMatchers.any(Duration.class));
            verify(metrics).stageDuration(org.mockito.ArgumentMatchers.eq(ReportingMetrics.Stage.QUERY),
                    any(Duration.class));
            verify(metrics).resources(ReportingMetrics.Resource.DATASETS, 1);
        }
    }

    @Test
    void evaluatesDeterministicFormulaCellsUsingTheFixedRunInstant() {
        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(null, datasets,
                    Clock.fixed(Instant.parse("2026-08-21T01:02:03Z"), ZoneId.of("UTC")));

            ReportComputationResult result = executor.execute(context(), formulaPlan(), Map.of(),
                    new ReportRunContext(Instant.parse("2020-01-01T00:00:00Z"), ZoneId.of("UTC"), Locale.ROOT), limits(), () -> { });

            assertThat(result.cellValues()).containsEntry("answer", ReportScalar.number("42"));
            assertThat(result.startedAt()).isEqualTo(Instant.parse("2020-01-01T00:00:00Z"));
        }
    }

    @Test
    void cancellationBeforeALayerFailsWithoutAPartialResult() {
        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportPlanExecutor executor = executor(null, datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), formulaPlan(), Map.of(), runContext(), limits(),
                    () -> { throw new IllegalStateException("cancelled"); }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
        }
    }

    @Test
    void datasetLayerFailsOnFirstCompletedFailureAndCancelsBlockedDatasets() throws Exception {
        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch slowInterrupted = new CountDownLatch(1);
        ReportBiReadPort biReadPort = new TestBiReadPort() {
            @Override
            public ReportDatasetLoadResult loadPinnedDataset(SecurityContext context, ReportDatasetLoadRequest request) {
                if (request.datasetVersionId().equals(101L)) {
                    slowStarted.countDown();
                    try {
                        Thread.sleep(TimeUnit.SECONDS.toMillis(30));
                    } catch (InterruptedException exception) {
                        slowInterrupted.countDown();
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("slow dataset interrupted", exception);
                    }
                    return loaded(101L, salesRows("HK", "1"), "slow");
                }
                if (request.datasetVersionId().equals(102L)) {
                    await(slowStarted);
                    throw new IllegalStateException("fast dataset failed");
                }
                throw new IllegalArgumentException("unexpected datasetVersionId " + request.datasetVersionId());
            }
        };

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(biReadPort, datasets, Clock.systemUTC());
            long startedNanos = System.nanoTime();

            assertThatThrownBy(() -> executor.execute(context(), twoDatasetPlan(), Map.of(), runContext(),
                    new ReportExecutionLimits(5_000, 100_000, Duration.ofSeconds(10), false, false), () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_DATASET_FAILED");

            assertThat(Duration.ofNanos(System.nanoTime() - startedNanos)).isLessThan(Duration.ofSeconds(2));
            assertThat(slowInterrupted.await(1, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void formalExecutionFailsWhenRequiredRegionCalculatedCellsContainErrorValue() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 201L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(formulaCell("bad_cell", 0, 0, ReportValueType.ERROR,
                                new ReportExpression.Literal(new ReportScalar.ErrorValue("BAD", "bad cell")))),
                        List.of(region("sales_region", "sales", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 201L, List.of()),
                "cell:bad_cell", new ReportPlanNode.FormulaNode("cell:bad_cell", "bad_cell",
                        new ReportExpression.Literal(new ReportScalar.ErrorValue("BAD", "bad cell")),
                        ReportValueType.ERROR, List.of("dataset:sales")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales", "cell:bad_cell"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region")),
                new ReportPlanLayer(List.of("cell:bad_cell"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(201L, loaded(201L, salesRows("HK", "100"), "sales"))),
                    datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), plan, Map.of(), runContext(), formalLimits(), () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_FORMULA_ERROR");
        }
    }

    @Test
    void formalExecutionFailsWhenRequiredTableSlotContainsErrorValue() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("bad", 211L, List.of("bad"))),
                List.of(sheet(List.of(), List.of())),
                List.of(new ReportResultSlot("bad_table", ReportSlotType.TABLE, "bad", null, null, null,
                        null, null, null)));
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:bad", new ReportPlanNode.DatasetNode("dataset:bad", "bad", 211L, List.of()),
                "slot:bad_table", new ReportPlanNode.SlotNode("slot:bad_table", "bad_table",
                        List.of("dataset:bad"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:bad")),
                new ReportPlanLayer(List.of("slot:bad_table"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(211L, loaded(211L, errorTable(), "bad"))),
                    datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), plan, Map.of(), runContext(), formalLimits(), () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_FORMULA_ERROR");
        }
    }

    @Test
    void currentRegionAggregateUsesRegionRowsInsteadOfDatasetKeyRows() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 301L, List.of("id", "region", "amount")),
                        dataset("north", 302L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of(region("north_region", "north", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 301L, List.of()),
                "dataset:north", new ReportPlanNode.DatasetNode("dataset:north", "north", 302L, List.of()),
                "rowmap:north_region", new ReportPlanNode.RowMapNode("rowmap:north_region", "north_region",
                        "north", List.of("dataset:north")),
                "cell:north_total", new ReportPlanNode.AggregateNode("cell:north_total",
                        ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_REGION, "sales",
                        "north_region", new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("rowmap:north_region", "dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales", "dataset:north")),
                new ReportPlanLayer(List.of("rowmap:north_region")),
                new ReportPlanLayer(List.of("cell:north_total"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(
                    301L, loaded(301L, salesRows("HK", "100", "HK", "50", "SG", "80"), "sales"),
                    302L, loaded(302L, salesRows("North", "10"), "north"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.cellValues()).containsEntry("north_total", ReportScalar.number("10"));
        }
    }

    @Test
    void rowMapUsesCompiledItemBandFormulaExpressionsOnly() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 321L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(
                        formulaCell("row_amount", 0, 0, ReportValueType.NUMBER,
                                new ReportExpression.Lookup("sales", "id", "amount",
                                        new ReportExpression.RowFieldRef("sales_region", "id"), null)),
                        formulaCell("outside_formula", 1, 0, ReportValueType.TEXT,
                                new ReportExpression.Literal(ReportScalar.text("outside")))
                ), List.of(region("sales_region", "sales", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 321L, List.of()),
                "cell:row_amount", new ReportPlanNode.FormulaNode("cell:row_amount", "row_amount",
                        new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("dataset:sales")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales", "cell:row_amount"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:row_amount", "rowmap:sales_region"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(321L, loaded(321L,
                    salesRows("HK", "7"), "sales"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.cellValues()).doesNotContainKey("row_amount");
            assertThat(result.regionResults().get("sales_region").rows().getFirst().calculatedCells())
                    .containsExactly(Map.entry("row_amount", ReportScalar.number("7")));
        }
    }

    @Test
    void repeatRowFormulaCanDependOnAnEarlierFormulaInTheCompiledDag() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 325L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(
                        formulaCell("amount_plus_one", 0, 0, ReportValueType.NUMBER,
                                new ReportExpression.Literal(ReportScalar.number("0"))),
                        formulaCell("amount_copy", 0, 1, ReportValueType.NUMBER,
                                new ReportExpression.Literal(ReportScalar.number("0")))
                ), List.of(region("sales_region", "sales", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 325L, List.of()),
                "cell:amount_copy", new ReportPlanNode.FormulaNode(
                        "cell:amount_copy", "amount_copy",
                        new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("dataset:sales")),
                "cell:amount_plus_one", new ReportPlanNode.FormulaNode(
                        "cell:amount_plus_one", "amount_plus_one",
                        new ReportExpression.Binary(ReportBinaryOperator.ADD,
                                new ReportExpression.CellRef("amount_copy"),
                                new ReportExpression.Literal(ReportScalar.number("1"))),
                        ReportValueType.NUMBER, List.of("cell:amount_copy")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode(
                        "rowmap:sales_region", "sales_region", "sales",
                        List.of("dataset:sales", "cell:amount_plus_one"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:amount_copy")),
                new ReportPlanLayer(List.of("cell:amount_plus_one")),
                new ReportPlanLayer(List.of("rowmap:sales_region"))));

        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportPlanExecutor executor = executor(bi(Map.of(325L, loaded(325L,
                    salesRows("HK", "7"), "sales"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(
                    context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.regionResults().get("sales_region").rows().getFirst().calculatedCells())
                    .containsEntry("amount_copy", ReportScalar.number("7"))
                    .containsEntry("amount_plus_one", ReportScalar.number("8"));
        }
    }

    @Test
    void currentGroupAggregateFormulaBuildsMultiGroupRegionAggregates() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 331L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(
                        formulaCell("group_total", 1, 0, ReportValueType.NUMBER,
                                new ReportExpression.Literal(new ReportScalar.ErrorValue("RAW", "raw aggregate")))
                ), List.of(new ReportRepeatRegion("sales_region", "sales", "row", "id", null,
                        new ReportRepeatBand(0, 0), "region", null, new ReportRepeatBand(1, 1), null,
                        100, ReportOverflowPolicy.SHIFT_DOWN)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 331L, List.of()),
                "aggregate_group_total", new ReportPlanNode.AggregateNode("aggregate_group_total",
                        ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_GROUP, "sales",
                        "sales_region", new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("rowmap:sales_region")),
                "cell:group_total", new ReportPlanNode.FormulaNode("cell:group_total", "group_total",
                        new ReportExpression.NodeRef("aggregate_group_total"), ReportValueType.NUMBER,
                        List.of("aggregate_group_total", "rowmap:sales_region")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales", "cell:group_total"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region")),
                new ReportPlanLayer(List.of("aggregate_group_total")),
                new ReportPlanLayer(List.of("cell:group_total"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(331L, loaded(331L,
                    salesRows("HK", "100", "HK", "50", "SG", "80"), "sales"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.cellValues()).doesNotContainKey("group_total");
            assertThat(result.regionResults().get("sales_region").groups())
                    .extracting(group -> group.groupValue())
                    .containsExactly(ReportScalar.text("HK"), ReportScalar.text("SG"));
            assertThat(result.regionResults().get("sales_region").groups())
                    .extracting(group -> group.aggregates().get("group_total"))
                    .containsExactly(ReportScalar.number("150"), ReportScalar.number("80"));
        }
    }

    @Test
    void nestedCurrentRegionAggregateNodeRefInsideItemFormulaUsesRegionAggregateValue() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 341L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(
                        formulaCell("region_total_plus_one", 0, 0, ReportValueType.NUMBER,
                                new ReportExpression.Literal(new ReportScalar.ErrorValue("RAW", "raw formula")))
                ), List.of(region("sales_region", "sales", null)))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 341L, List.of()),
                "aggregate_region_total", new ReportPlanNode.AggregateNode("aggregate_region_total",
                        ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_REGION, "sales",
                        "sales_region", new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("rowmap:sales_region")),
                "cell:region_total_plus_one", new ReportPlanNode.FormulaNode("cell:region_total_plus_one",
                        "region_total_plus_one", new ReportExpression.Binary(ReportBinaryOperator.ADD,
                        new ReportExpression.NodeRef("aggregate_region_total"),
                        new ReportExpression.Literal(ReportScalar.number("1"))), ReportValueType.NUMBER,
                        List.of("aggregate_region_total", "rowmap:sales_region")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region")),
                new ReportPlanLayer(List.of("aggregate_region_total")),
                new ReportPlanLayer(List.of("cell:region_total_plus_one"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(341L, loaded(341L,
                    salesRows("HK", "100", "SG", "50"), "sales"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.cellValues()).doesNotContainKey("region_total_plus_one");
            assertThat(result.regionResults().get("sales_region").regionAggregates())
                    .containsEntry("aggregate_region_total", ReportScalar.number("150"));
            assertThat(result.regionResults().get("sales_region").rows())
                    .extracting(row -> row.calculatedCells().get("region_total_plus_one"))
                    .containsExactly(ReportScalar.number("151"), ReportScalar.number("151"));
        }
    }

    @Test
    void nestedCurrentGroupAggregateNodeRefInsideItemFormulaBuildsMultiGroupValues() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 351L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(
                        formulaCell("group_total_plus_one", 0, 0, ReportValueType.NUMBER,
                                new ReportExpression.Literal(new ReportScalar.ErrorValue("RAW", "raw formula")))
                ), List.of(region("sales_region", "sales", "region")))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 351L, List.of()),
                "aggregate_group_total", new ReportPlanNode.AggregateNode("aggregate_group_total",
                        ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_GROUP, "sales",
                        "sales_region", new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("rowmap:sales_region")),
                "cell:group_total_plus_one", new ReportPlanNode.FormulaNode("cell:group_total_plus_one",
                        "group_total_plus_one", new ReportExpression.Binary(ReportBinaryOperator.ADD,
                        new ReportExpression.NodeRef("aggregate_group_total"),
                        new ReportExpression.Literal(ReportScalar.number("1"))), ReportValueType.NUMBER,
                        List.of("aggregate_group_total", "rowmap:sales_region")),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region")),
                new ReportPlanLayer(List.of("aggregate_group_total")),
                new ReportPlanLayer(List.of("cell:group_total_plus_one"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(351L, loaded(351L,
                    salesRows("HK", "100", "HK", "50", "SG", "80"), "sales"))), datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            assertThat(result.cellValues()).doesNotContainKey("group_total_plus_one");
            assertThat(result.regionResults().get("sales_region").groups())
                    .extracting(group -> group.aggregates().get("aggregate_group_total"))
                    .containsExactly(ReportScalar.number("150"), ReportScalar.number("80"));
            assertThat(result.regionResults().get("sales_region").rows())
                    .extracting(row -> row.calculatedCells().get("group_total_plus_one"))
                    .containsExactly(ReportScalar.number("151"), ReportScalar.number("151"),
                            ReportScalar.number("81"));
        }
    }

    @Test
    void currentGroupScalarAggregateFailsInsteadOfUsingTheWholeDataset() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 311L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of(region("sales_region", "sales", "region")))),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 311L, List.of()),
                "rowmap:sales_region", new ReportPlanNode.RowMapNode("rowmap:sales_region", "sales_region",
                        "sales", List.of("dataset:sales")),
                "cell:group_total", new ReportPlanNode.AggregateNode("cell:group_total",
                        ReportAggregateOperation.SUM, ReportAggregateScope.CURRENT_GROUP, "sales",
                        "sales_region", new ReportExpression.RowFieldRef("amount"), ReportValueType.NUMBER,
                        List.of("rowmap:sales_region"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("rowmap:sales_region")),
                new ReportPlanLayer(List.of("cell:group_total"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(311L, loaded(311L,
                    salesRows("HK", "100", "HK", "50", "SG", "80"), "sales"))), datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_AGGREGATE_SCOPE");
        }
    }

    @Test
    void slotsExposeExternalTypedValuesAndCellRangeUsesPhysicalWorkbookOrder() {
        ReportChartSpec chartSpec = new ReportChartSpec("sales_table_alias", "name", List.of("amount"));
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 401L, List.of("name", "amount"))),
                List.of(sheet(List.of(
                        valueCell("cell_a", 0, 1, ReportValueType.TEXT, ReportScalar.text("TR")),
                        labelCell("cell_b", 1, 0, ReportValueType.TEXT, "BL"),
                        formulaCell("cell_c", 0, 0, ReportValueType.TEXT, new ReportExpression.Literal(ReportScalar.text("TL"))),
                        formulaCell("cell_d", 1, 1, ReportValueType.TEXT, new ReportExpression.Literal(ReportScalar.text("BR")))
                ), List.of())),
                List.of(
                        new ReportResultSlot("sales_table", ReportSlotType.TABLE, "sales", null, null,
                                null, null, null, null),
                        new ReportResultSlot("sales_table_alias", ReportSlotType.TABLE, null, null, null,
                                "sales_table", null, null, null),
                        new ReportResultSlot("sales_chart", ReportSlotType.CHART, null, null, null,
                                null, null, null, chartSpec),
                        new ReportResultSlot("range", ReportSlotType.CELL_RANGE, null, null, null,
                                null, "cell_c", "cell_d", null)
                ));
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 401L, List.of()),
                "cell:cell_c", formulaNode("cell_c", ReportScalar.text("TL")),
                "cell:cell_d", formulaNode("cell_d", ReportScalar.text("BR")),
                "slot:sales_table", new ReportPlanNode.SlotNode("slot:sales_table", "sales_table",
                        List.of("dataset:sales")),
                "slot:sales_table_alias", new ReportPlanNode.SlotNode("slot:sales_table_alias",
                        "sales_table_alias", List.of("slot:sales_table")),
                "slot:sales_chart", new ReportPlanNode.SlotNode("slot:sales_chart", "sales_chart",
                        List.of("slot:sales_table_alias")),
                "slot:range", new ReportPlanNode.SlotNode("slot:range", "range",
                        List.of("cell:cell_c", "cell:cell_d"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales", "cell:cell_c", "cell:cell_d")),
                new ReportPlanLayer(List.of("slot:sales_table", "slot:range")),
                new ReportPlanLayer(List.of("slot:sales_table_alias")),
                new ReportPlanLayer(List.of("slot:sales_chart"))));

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(401L, loaded(401L, chartTable(), "sales"))),
                    datasets, Clock.systemUTC());

            ReportComputationResult result = executor.execute(context(), plan, Map.of(), runContext(), limits(), () -> { });

            ReportSlotResult tableSlot = result.slotResults().get("sales_table");
            assertThat(tableSlot.value()).isInstanceOf(ReportTable.class).isNotInstanceOf(ReportNodeValue.class);
            assertThat(result.slotResults().get("sales_table_alias").value()).isSameAs(tableSlot.value());

            Object chart = result.slotResults().get("sales_chart").value();
            assertThat(chart).isNotInstanceOf(ReportNodeValue.class).hasFieldOrProperty("chartSpec")
                    .hasFieldOrProperty("tableValue");
            assertThat(property(chart, "chartSpec")).isEqualTo(chartSpec);
            assertThat(property(chart, "tableValue")).isSameAs(tableSlot.value());

            Object range = result.slotResults().get("range").value();
            assertThat(range).isNotInstanceOf(ReportNodeValue.class).isNotInstanceOf(Map.class)
                    .hasFieldOrProperty("values");
            assertThat(rangeValues(range)).containsExactly(
                    Map.entry("cell_c", ReportScalar.text("TL")),
                    Map.entry("cell_a", ReportScalar.text("TR")),
                    Map.entry("cell_b", ReportScalar.text("BL")),
                    Map.entry("cell_d", ReportScalar.text("BR"))
            );
        }
    }

    @Test
    void aggregateScanChecksCancellationAfterEvery256Rows() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 501L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of())),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 501L, List.of()),
                "cell:total", new ReportPlanNode.AggregateNode("cell:total", ReportAggregateOperation.SUM,
                        ReportAggregateScope.DATASET, "sales", null, new ReportExpression.RowFieldRef("amount"),
                        ReportValueType.NUMBER, List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:total"))));
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 4) {
                throw new IllegalStateException("cancelled");
            }
        };

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(501L, loaded(501L, salesRows(256), "sales"))),
                    datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), plan, Map.of(), runContext(), limits(), probe))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
            assertThat(checks).hasValue(4);
        }
    }

    @Test
    void aggregateEvaluatorScanChecksCancellationBeforeScanningCollectedValues() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 511L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of())),
                List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode("dataset:sales", "sales", 511L, List.of()),
                "cell:total", new ReportPlanNode.AggregateNode("cell:total", ReportAggregateOperation.SUM,
                        ReportAggregateScope.DATASET, "sales", null, new ReportExpression.RowFieldRef("amount"),
                        ReportValueType.NUMBER, List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:total"))));
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 4) {
                throw new IllegalStateException("cancelled");
            }
        };

        try (var datasets = Executors.newFixedThreadPool(2)) {
            ReportPlanExecutor executor = executor(bi(Map.of(511L, loaded(511L, salesRows(255), "sales"))),
                    datasets, Clock.systemUTC());

            assertThatThrownBy(() -> executor.execute(context(), plan, Map.of(), runContext(), limits(), probe))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
            assertThat(checks).hasValue(4);
        }
    }

    @Test
    void cpuAggregateStopsAtTheFirstBoundedBatchAfterDeadlineExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-08-21T00:00:00Z"));
        AtomicInteger evaluatedRows = new AtomicInteger();
        ReportExpressionEvaluator evaluator = mock(ReportExpressionEvaluator.class);
        when(evaluator.evaluate(any(), any())).thenAnswer(invocation -> {
            if (evaluatedRows.incrementAndGet() == 256) {
                clock.advance(Duration.ofSeconds(11));
            }
            return ReportScalar.number("1");
        });
        ReportDefinitionPayload definition = definition(
                List.of(dataset("sales", 521L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of())), List.of());
        CompiledReportPlan plan = plan(definition, Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 521L, List.of()),
                "cell:total", new ReportPlanNode.AggregateNode(
                        "cell:total", ReportAggregateOperation.SUM, ReportAggregateScope.DATASET,
                        "sales", null, new ReportExpression.RowFieldRef("amount"),
                        ReportValueType.NUMBER, List.of("dataset:sales"))
        ), List.of(
                new ReportPlanLayer(List.of("dataset:sales")),
                new ReportPlanLayer(List.of("cell:total"))));

        try (var datasets = Executors.newSingleThreadExecutor()) {
            ReportAggregateEvaluator aggregateEvaluator = new ReportAggregateEvaluator();
            ReportPlanExecutor executor = new ReportPlanExecutor(
                    bi(Map.of(521L, loaded(521L, salesRows(512), "sales"))), evaluator,
                    new ReportRepeatRegionEvaluator(evaluator, aggregateEvaluator),
                    aggregateEvaluator, datasets, clock);

            assertThatThrownBy(() -> executor.execute(
                    context(), plan, Map.of(), runContext(), limits(), () -> { }))
                    .isInstanceOf(ReportExecutionFailure.class)
                    .extracting("code").isEqualTo("REPORT_EXECUTION_TIMEOUT");
            assertThat(evaluatedRows).hasValue(256);
        }
    }

    private static ReportExecutionLimits limits() { return new ReportExecutionLimits(5_000, 100_000, java.time.Duration.ofSeconds(10), false, false); }
    private static ReportExecutionLimits formalLimits() { return new ReportExecutionLimits(5_000, 100_000, java.time.Duration.ofSeconds(10), true, true); }
    private static ReportExecutionLimits formalLimitsWithRepeatMaximum(int maximumRepeatRows) {
        ReportingProperties properties = new ReportingProperties();
        properties.getLimits().setMaximumRepeatRows(maximumRepeatRows);
        return ReportExecutionLimits.formal(properties);
    }
    private static ReportRunContext runContext() { return new ReportRunContext(Instant.parse("2020-01-01T00:00:00Z"), ZoneId.of("UTC"), Locale.ROOT); }
    private static CompiledReportPlan formulaPlan() {
        ReportPlanNode formula = new ReportPlanNode.FormulaNode("cell:answer", "answer", new ReportExpression.Literal(ReportScalar.number("42")), ReportValueType.NUMBER, List.of());
        return new CompiledReportPlan("report-compiler-v1", 1, new tools.jackson.databind.json.JsonMapper().createObjectNode(), Map.of("cell:answer", formula), List.of(new ReportPlanLayer(List.of("cell:answer"))), List.of(), "definition", "plan");
    }
    private static CompiledReportPlan twoDatasetPlan() {
        ReportDefinitionPayload definition = definition(
                List.of(dataset("slow", 101L, List.of("id", "region", "amount")),
                        dataset("fast", 102L, List.of("id", "region", "amount"))),
                List.of(sheet(List.of(), List.of())),
                List.of());
        return plan(definition, Map.of(
                "dataset:slow", new ReportPlanNode.DatasetNode("dataset:slow", "slow", 101L, List.of()),
                "dataset:fast", new ReportPlanNode.DatasetNode("dataset:fast", "fast", 102L, List.of())
        ), List.of(new ReportPlanLayer(List.of("dataset:slow", "dataset:fast"))));
    }
    private static CompiledReportPlan plan(ReportDefinitionPayload definition, Map<String, ReportPlanNode> nodes,
                                           List<ReportPlanLayer> layers) {
        return new CompiledReportPlan("report-compiler-v1", 1, new ReportCanonicalJson().tree(definition),
                nodes, layers, List.of(), "definition", "plan");
    }
    private static ReportPlanExecutor executor(ReportBiReadPort biReadPort, ExecutorService datasets, Clock clock) {
        ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator(BuiltInReportFunctions.createRegistry());
        ReportAggregateEvaluator aggregateEvaluator = new ReportAggregateEvaluator();
        return new ReportPlanExecutor(biReadPort, evaluator,
                new ReportRepeatRegionEvaluator(evaluator, aggregateEvaluator), aggregateEvaluator, datasets, clock);
    }
    private static ReportBiReadPort bi(Map<Long, ReportDatasetLoadResult> results) {
        return new TestBiReadPort() {
            @Override
            public ReportDatasetLoadResult loadPinnedDataset(SecurityContext context, ReportDatasetLoadRequest request) {
                ReportDatasetLoadResult result = results.get(request.datasetVersionId());
                if (result == null) {
                    throw new IllegalArgumentException("unexpected datasetVersionId " + request.datasetVersionId());
                }
                return result;
            }
        };
    }
    private static ReportDatasetLoadResult loaded(Long versionId, ReportTable table, String stamp) {
        return new ReportDatasetLoadResult(versionId, table, false, Instant.parse("2026-08-21T00:00:00Z"), stamp);
    }
    private static ReportDefinitionPayload definition(List<ReportDatasetBinding> datasets,
                                                      List<ReportSheetDefinition> sheets,
                                                      List<ReportResultSlot> slots) {
        return new ReportDefinitionPayload(1, "Report", List.of(), datasets, new ReportWorkbook(sheets),
                slots, new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT);
    }
    private static ReportSheetDefinition sheet(List<ReportCellDefinition> cells, List<ReportRepeatRegion> regions) {
        return new ReportSheetDefinition("main", "Main", cells, List.of(), regions);
    }
    private static ReportDatasetBinding dataset(String key, Long versionId, List<String> fields) {
        return new ReportDatasetBinding(key, versionId, Map.of(), fields, List.of(), Set.of(), 10_000);
    }
    private static ReportRepeatRegion region(String key, String datasetKey, String groupByField) {
        return new ReportRepeatRegion(key, datasetKey, "row", "id", null, new ReportRepeatBand(0, 0),
                groupByField, null, null, null, 10_000, ReportOverflowPolicy.SHIFT_DOWN);
    }
    private static ReportCellDefinition formulaCell(String key, int row, int column, ReportValueType type,
                                                    ReportExpression expression) {
        return new ReportCellDefinition(key, new ReportCellPosition("main", row, column), ReportCellKind.FORMULA,
                type, null, null, expression, style());
    }
    private static ReportCellDefinition valueCell(String key, int row, int column, ReportValueType type,
                                                  ReportScalar literal) {
        return new ReportCellDefinition(key, new ReportCellPosition("main", row, column), ReportCellKind.VALUE,
                type, null, literal, null, style());
    }
    private static ReportCellDefinition labelCell(String key, int row, int column, ReportValueType type,
                                                  String label) {
        return new ReportCellDefinition(key, new ReportCellPosition("main", row, column), ReportCellKind.LABEL,
                type, label, null, null, style());
    }
    private static ReportPlanNode.FormulaNode formulaNode(String cellKey, ReportScalar value) {
        return new ReportPlanNode.FormulaNode("cell:" + cellKey, cellKey, new ReportExpression.Literal(value),
                value.type(), List.of());
    }
    private static ReportCellStyle style() {
        return new ReportCellStyle(null, null, false, false, ReportCellStyle.HorizontalAlignment.LEFT,
                ReportCellStyle.VerticalAlignment.TOP, ReportCellStyle.Border.NONE, ReportCellStyle.Fill.NONE, true);
    }
    private static ReportTable salesRows(String... regionAmountPairs) {
        ArrayList<ReportRow> rows = new ArrayList<>();
        for (int index = 0; index < regionAmountPairs.length; index += 2) {
            rows.add(new ReportRow(Map.of("id", ReportScalar.text("id" + index),
                    "region", ReportScalar.text(regionAmountPairs[index]),
                    "amount", ReportScalar.number(regionAmountPairs[index + 1]))));
        }
        return new ReportTable(List.of(new ReportColumn("id", ReportValueType.TEXT),
                new ReportColumn("region", ReportValueType.TEXT),
                new ReportColumn("amount", ReportValueType.NUMBER)), rows);
    }
    private static ReportTable salesRows(int rows) {
        ArrayList<ReportRow> values = new ArrayList<>();
        for (int index = 0; index < rows; index++) {
            values.add(new ReportRow(Map.of("id", ReportScalar.text("id" + index),
                    "region", ReportScalar.text("HK"), "amount", ReportScalar.number("1"))));
        }
        return new ReportTable(List.of(new ReportColumn("id", ReportValueType.TEXT),
                new ReportColumn("region", ReportValueType.TEXT),
                new ReportColumn("amount", ReportValueType.NUMBER)), values);
    }
    private static ReportTable errorTable() {
        return new ReportTable(List.of(new ReportColumn("bad", ReportValueType.ERROR)),
                List.of(new ReportRow(Map.of("bad", new ReportScalar.ErrorValue("BAD", "bad value")))));
    }
    private static ReportTable chartTable() {
        return new ReportTable(List.of(new ReportColumn("name", ReportValueType.TEXT),
                new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(new ReportRow(Map.of("name", ReportScalar.text("HK"), "amount", ReportScalar.number("100")))));
    }
    private static Object property(Object source, String property) {
        try {
            return source.getClass().getMethod(property).invoke(source);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("missing property " + property + " on " + source.getClass().getName(), exception);
        }
    }
    @SuppressWarnings("unchecked")
    private static Map<String, ReportScalar> rangeValues(Object source) {
        return (Map<String, ReportScalar>) property(source, "values");
    }
    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for dataset start");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", exception);
        }
    }
    private static SecurityContext context() { return new SecurityContext(new TenantContext(1L, "tenant", "ADMIN", "Tenant", 1L), new AppContext(1L, "app-one", "App One", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "test", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace"); }
    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }

    private abstract static class TestBiReadPort implements ReportBiReadPort {
        @Override
        public ReportCatalogPage<ReportDatasetContract> pagePublishedDatasets(SecurityContext context, String keyword,
                                                                              int offset, int limit) {
            return new ReportCatalogPage<>(List.of(), 0, offset, limit);
        }
        @Override
        public ReportCatalogPage<ReportMetricContract> pagePublishedMetrics(SecurityContext context, Long datasetId,
                                                                            String keyword, int offset, int limit) {
            return new ReportCatalogPage<>(List.of(), 0, offset, limit);
        }
        @Override
        public ReportDatasetContract resolveDatasetForCompilation(SecurityContext context,
                                                                  Long datasetVersionId,
                                                                  ReportDependencyResolutionMode mode) {
            throw new IllegalStateException();
        }
        @Override
        public ReportMetricContract resolveMetricForCompilation(SecurityContext context, Long metricId,
                                                                Long metricVersionId,
                                                                ReportDependencyResolutionMode mode) {
            throw new IllegalStateException();
        }
        @Override
        public ReportDatasetContract verifyDatasetVersionForExecution(
                SecurityContext context, Long datasetVersionId
        ) {
            throw new IllegalStateException();
        }
        @Override
        public ReportMetricContract verifyMetricVersionForExecution(
                SecurityContext context, Long metricVersionId
        ) {
            throw new IllegalStateException();
        }
    }
}
