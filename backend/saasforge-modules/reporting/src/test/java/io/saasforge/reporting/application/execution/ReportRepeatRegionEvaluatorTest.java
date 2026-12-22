package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportEvaluationContext;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportLookupResolver;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportRepeatRegionEvaluatorTest {

    private final ReportRepeatRegionEvaluator evaluator = new ReportRepeatRegionEvaluator(
            new ReportExpressionEvaluator(BuiltInReportFunctions.createRegistry()), new ReportAggregateEvaluator());

    @Test
    void expressionGroupsAliasesAndFreezesGroupValueWithoutChangingSource() {
        var original = salesRegion("region", null);
        var grouping = new ReportExpression.Literal(ReportScalar.text("ASIA"));
        var region = new ReportRepeatRegion(original.regionKey(), original.datasetKey(), original.rowAlias(),
                original.rowKeyField(), original.headerBand(), original.itemBand(), original.groupByField(),
                original.groupHeaderBand(), original.groupFooterBand(), original.footerBand(), original.layout(),
                original.maximumRows(), original.overflowPolicy(), null, grouping);
        Map<String, ReportExpression> formulas = new LinkedHashMap<>(scopedAggregateExpressions());
        formulas.put("group_title", new ReportExpression.RowFieldRef("region"));
        formulas.put("original_category", new ReportExpression.RowFieldRef("region"));
        var result = evaluator.evaluate(region, salesRows("HK", "100", "SG", "50"), formulas,
                context(), 100, neverCancelled(), null, java.util.Set.of("group_title", "group_amount_sum"));
        assertThat(result.groups()).hasSize(1);
        assertThat(result.groups().getFirst().aggregates())
                .containsEntry("group_title", ReportScalar.text("ASIA"))
                .containsEntry("group_amount_sum", ReportScalar.number("150"));
        assertThat(result.rows()).allSatisfy(row -> assertThat(row.groupValue()).isEqualTo(ReportScalar.text("ASIA")));
        assertThat(result.rows().getFirst().sourceValues()).containsEntry("region", ReportScalar.text("HK"));
        assertThat(result.rows().getFirst().calculatedCells()).containsEntry("original_category", ReportScalar.text("HK"));
    }

    @Test
    void groupBandLabelsAndTotalsArePersistedOncePerGroupFromAst() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>(scopedAggregateExpressions());
        expressions.put("group_title", new ReportExpression.Conditional(
                new ReportExpression.Binary(ReportBinaryOperator.EQUAL, new ReportExpression.RowFieldRef("region"),
                        new ReportExpression.Literal(ReportScalar.text("HK"))),
                new ReportExpression.Literal(ReportScalar.text("Hong Kong")),
                new ReportExpression.Literal(ReportScalar.text("Singapore"))));
        var result = evaluator.evaluate(salesRegion("region", null), salesRows("HK", "100", "HK", "50", "SG", "80"),
                expressions, context(), 100, neverCancelled(), null, java.util.Set.of("group_title", "group_amount_sum"));
        assertThat(result.groups()).extracting(group -> group.aggregates().get("group_title"))
                .containsExactly(ReportScalar.text("Hong Kong"), ReportScalar.text("Singapore"));
        assertThat(result.groups()).extracting(group -> group.aggregates().get("group_amount_sum"))
                .containsExactly(ReportScalar.number("150"), ReportScalar.number("80"));
    }

    @Test
    void filterPrecedesGroupingAndAppliesLimitToIncludedRows() {
        ReportExpression filter = new ReportExpression.Binary(ReportBinaryOperator.EQUAL,
                new ReportExpression.RowFieldRef("region"),
                new ReportExpression.Literal(ReportScalar.text("HK")));
        ReportRepeatRegionResult result = evaluator.evaluate(salesRegion("region", null),
                salesRows("SG", "900", "HK", "7", "HK", "5"), scopedAggregateExpressions(),
                context(), 2, neverCancelled(), filter);
        assertThat(result.rows()).hasSize(2);
        assertThat(result.groups()).extracting(ReportRepeatGroupResult::groupValue)
                .containsExactly(ReportScalar.text("HK"));
        assertThat(result.regionAggregates()).containsEntry("region_amount_sum", ReportScalar.number("12"));
        assertThat(result.groups().getFirst().aggregates())
                .containsEntry("group_amount_sum", ReportScalar.number("12"));
    }

    @Test
    void syntheticScalePreservesChainedCellsGroupedTotalsAndLookupWithAllocationMeasurement() {
        Map<String, ReportScalar> globals = new LinkedHashMap<>();
        for (int index = 0; index < 400; index++) {
            globals.put("global" + index, ReportScalar.number("9"));
        }
        ReportEvaluationContext context = new ReportEvaluationContext(Map.of(), globals,
                new ReportRow(Map.of()), globals, (key, value) -> ReportScalar.number("3"),
                Instant.EPOCH, ZoneId.of("UTC"), Locale.ROOT);
        Map<String, ReportExpression> formulas = new LinkedHashMap<>(scopedAggregateExpressions());
        formulas.put("c0", new ReportExpression.RowFieldRef("amount"));
        for (int index = 1; index < 20; index++) {
            formulas.put("c" + index, new ReportExpression.Binary(ReportBinaryOperator.ADD,
                    new ReportExpression.CellRef("c" + (index - 1)),
                    new ReportExpression.IndexedLookup("lookup", new ReportExpression.RowFieldRef("id"), null)));
        }
        ReportTable table = salesRows(1000);
        com.sun.management.ThreadMXBean allocations = (com.sun.management.ThreadMXBean)
                java.lang.management.ManagementFactory.getThreadMXBean();
        for (int iteration = 0; iteration < 3; iteration++) {
            long beforeBytes = allocations.getThreadAllocatedBytes(Thread.currentThread().threadId());
            long started = System.nanoTime();
            ReportRepeatRegionResult result = evaluator.evaluate(salesRegion("region", "id"),
                    table, formulas, context, 1000, neverCancelled());
            long elapsed = System.nanoTime() - started;
            long allocatedBytes = allocations.getThreadAllocatedBytes(Thread.currentThread().threadId()) - beforeBytes;
            assertThat(result.rows()).hasSize(1000).allSatisfy(row -> assertThat(row.calculatedCells())
                    .containsEntry("c19", ReportScalar.number("58"))
                    .containsEntry("group_amount_sum", ReportScalar.number("1000")));
            assertThat(result.regionAggregates()).containsEntry("region_amount_sum", ReportScalar.number("1000"));
            assertThat(result.groups()).hasSize(1);
            assertThat(context.cells()).isEqualTo(globals);
            System.out.printf("REPORT_SCALE rows=1000 formulas=22 globals=400 iteration=%d allocatedBytes=%d elapsedNanos=%d%n",
                    iteration, allocatedBytes, elapsed);
        }
    }

    @Test
    void zeroRowsProduceNoRuntimeMetadataRows() {
        ReportRepeatRegionResult result = evaluator.evaluate(
                salesRegion(null, null), emptySalesTable(), itemExpressions(), context(), 100, neverCancelled());

        assertThat(result.rows()).isEmpty();
        assertThat(result.groups()).isEmpty();
        assertThat(result.regionAggregates().get("amount_sum")).isEqualTo(ReportScalar.number("0"));
        assertThat(result.totalRows()).isZero();
    }

    @Test
    void oneGroupingLevelUsesStableSourceOrderAndScopedAggregates() {
        ReportRepeatRegionResult result = evaluator.evaluate(
                salesRegion("region", null), salesRows("HK", "100", "HK", "50", "SG", "80"),
                scopedAggregateExpressions(), context(), 100, neverCancelled());

        assertThat(result.rows()).extracting(row -> row.sourceValues().get("region"))
                .containsExactly(ReportScalar.text("HK"), ReportScalar.text("HK"), ReportScalar.text("SG"));
        assertThat(result.groups()).extracting(ReportRepeatGroupResult::groupValue)
                .containsExactly(ReportScalar.text("HK"), ReportScalar.text("SG"));
        assertThat(result.regionAggregates())
                .containsExactly(Map.entry("region_amount_sum", ReportScalar.number("230")));
        assertThat(result.groups()).extracting(group -> group.aggregates())
                .containsExactly(
                        Map.of("group_amount_sum", ReportScalar.number("150")),
                        Map.of("group_amount_sum", ReportScalar.number("80"))
                );
        assertThat(result.groups()).extracting(group -> group.aggregates().get("group_amount_sum"))
                .containsExactly(ReportScalar.number("150"), ReportScalar.number("80"));
    }

    @Test
    void rowFormulasUseTheCurrentSourceRow() {
        ReportRepeatRegionResult result = evaluator.evaluate(salesRegion(null, null), salesRows("HK", "7"),
                itemExpressions(), context(), 100, neverCancelled());

        assertThat(result.rows().getFirst().calculatedCells())
                .containsEntry("amount_copy", ReportScalar.number("7"))
                .containsEntry("amount_doubled", ReportScalar.number("14"));
    }

    @Test
    void laterRowFormulaCanReferenceAggregateBackedFormulaCell() {
        ReportRepeatRegionResult result = evaluator.evaluate(
                salesRegion(null, null), salesRows("HK", "7", "SG", "5"),
                aggregateDependentExpressions(), context(), 100, neverCancelled());

        assertThat(result.rows()).allSatisfy(row -> assertThat(row.calculatedCells())
                .containsEntry("amount_sum", ReportScalar.number("12"))
                .containsEntry("amount_sum_plus_one", ReportScalar.number("13")));
    }

    @Test
    void rowLimitFailsInsteadOfTruncating() {
        assertThatThrownBy(() -> evaluator.evaluate(
                salesRegion(null, null), salesRows("HK", "1", "HK", "2"), itemExpressions(), context(), 1,
                neverCancelled()))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessage("RepeatRegion sales_rows exceeds 1 rows");
    }

    @Test
    void duplicateConfiguredRowKeyFailsWithADiagnostic() {
        assertThatThrownBy(() -> evaluator.evaluate(salesRegion(null, "id"), duplicateIdSalesRows(),
                itemExpressions(), context(), 100, neverCancelled()))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessageContaining("RepeatRegion sales_rows has duplicate rowKey")
                .hasMessageContaining("dup");
    }

    @Test
    void currentGroupAggregateRequiresConfiguredGrouping() {
        assertThatThrownBy(() -> evaluator.evaluate(salesRegion(null, null), salesRows("HK", "1"),
                groupAggregateExpressions(), context(), 100, neverCancelled()))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessage("RepeatRegion sales_rows has CURRENT_GROUP aggregate without groupByField");
    }

    @Test
    void datasetAggregateIsRejectedWithoutFullDatasetContext() {
        assertThatThrownBy(() -> evaluator.evaluate(salesRegion("region", null), salesRows("HK", "1"),
                datasetAggregateExpressions(), context(), 100, neverCancelled()))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessage("RepeatRegion sales_rows cannot evaluate DATASET aggregate without dataset context");
    }

    @Test
    void cancellationIsCheckedBeforeWorkAndAfterEvery256Rows() {
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 2) {
                throw new ReportFormulaException("report execution cancelled");
            }
        };

        assertThatThrownBy(() -> evaluator.evaluate(salesRegion(null, null), salesRows(257), itemExpressions(),
                context(), 300, probe))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessage("report execution cancelled");
        assertThat(checks).hasValue(2);
    }

    @Test
    void cancellationIsCheckedAfterProcessingExactly256Rows() {
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 2) {
                throw new ReportFormulaException("report execution cancelled");
            }
        };

        assertThatThrownBy(() -> evaluator.evaluate(salesRegion(null, null), salesRows(256), itemExpressions(),
                context(), 300, probe))
                .isInstanceOf(ReportFormulaException.class)
                .hasMessage("report execution cancelled");
        assertThat(checks).hasValue(2);
    }

    private static Map<String, ReportExpression> itemExpressions() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>();
        expressions.put("amount_copy", new ReportExpression.RowFieldRef("amount"));
        expressions.put("amount_doubled", new ReportExpression.Binary(ReportBinaryOperator.MULTIPLY,
                new ReportExpression.RowFieldRef("amount"), new ReportExpression.Literal(ReportScalar.number("2"))));
        expressions.put("amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_REGION, new ReportExpression.RowFieldRef("amount")));
        return expressions;
    }

    private static Map<String, ReportExpression> scopedAggregateExpressions() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>();
        expressions.put("amount_copy", new ReportExpression.RowFieldRef("amount"));
        expressions.put("region_amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_REGION, new ReportExpression.RowFieldRef("amount")));
        expressions.put("group_amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_GROUP, new ReportExpression.RowFieldRef("amount")));
        return expressions;
    }

    private static Map<String, ReportExpression> aggregateDependentExpressions() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>();
        expressions.put("amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_REGION, new ReportExpression.RowFieldRef("amount")));
        expressions.put("amount_sum_plus_one", new ReportExpression.Binary(ReportBinaryOperator.ADD,
                new ReportExpression.CellRef("amount_sum"),
                new ReportExpression.Literal(ReportScalar.number("1"))));
        return expressions;
    }

    private static Map<String, ReportExpression> groupAggregateExpressions() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>();
        expressions.put("group_amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.CURRENT_GROUP, new ReportExpression.RowFieldRef("amount")));
        return expressions;
    }

    private static Map<String, ReportExpression> datasetAggregateExpressions() {
        Map<String, ReportExpression> expressions = new LinkedHashMap<>();
        expressions.put("dataset_amount_sum", new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                ReportAggregateScope.DATASET, new ReportExpression.RowFieldRef("amount")));
        return expressions;
    }

    private static ReportRepeatRegion salesRegion(String groupByField, String rowKeyField) {
        return new ReportRepeatRegion("sales_rows", "sales", "row", rowKeyField, null,
                new ReportRepeatBand(0, 0), groupByField, null, null, null, 1_000,
                ReportOverflowPolicy.SHIFT_DOWN);
    }

    private static ReportTable emptySalesTable() {
        return new ReportTable(salesColumns(), List.of());
    }

    private static ReportTable salesRows(String... regionAmountPairs) {
        List<ReportRow> rows = new ArrayList<>();
        for (int index = 0; index < regionAmountPairs.length; index += 2) {
            rows.add(salesRow("id" + index, regionAmountPairs[index], regionAmountPairs[index + 1]));
        }
        return new ReportTable(salesColumns(), rows);
    }

    private static ReportTable salesRows(int count) {
        List<ReportRow> rows = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            rows.add(salesRow("id" + index, "HK", "1"));
        }
        return new ReportTable(salesColumns(), rows);
    }

    private static ReportTable duplicateIdSalesRows() {
        return new ReportTable(salesColumns(), List.of(salesRow("dup", "HK", "1"), salesRow("dup", "SG", "2")));
    }

    private static List<ReportColumn> salesColumns() {
        return List.of(new ReportColumn("id", ReportValueType.TEXT), new ReportColumn("region", ReportValueType.TEXT),
                new ReportColumn("amount", ReportValueType.NUMBER));
    }

    private static ReportRow salesRow(String id, String region, String amount) {
        return new ReportRow(Map.of("id", ReportScalar.text(id), "region", ReportScalar.text(region),
                "amount", ReportScalar.number(amount)));
    }

    private static ReportEvaluationContext context() {
        return new ReportEvaluationContext(Map.of(), Map.of(), new ReportRow(Map.of()), Map.of(),
                ReportLookupResolver.none(), Instant.parse("2026-08-21T00:00:00Z"), ZoneId.of("UTC"), Locale.ROOT);
    }

    private static ReportCancellationProbe neverCancelled() {
        return () -> { };
    }
}
