package io.saasforge.reporting.application.release;

import tools.jackson.databind.node.ObjectNode;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportUnaryOperator;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportPortableReferenceCodecTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportPortableReferenceCodec codec = new ReportPortableReferenceCodec(canonicalJson);

    @Test
    void remapsNativeVersionSlotsAcrossNestedExpressionsWithoutChangingLiterals() {
        var target = codec.remap(payload(), Map.of(
                new ReportPortableReferenceCodec.ReferenceKey("BI_DATASET_VERSION", 101L), 901L,
                new ReportPortableReferenceCodec.ReferenceKey("BI_METRIC_VERSION", 201L), 902L));
        assertThat(target.datasets().getFirst().datasetVersionId()).isEqualTo(901L);
        assertThat(metricVersions(target.datasets().getFirst().parameterBindings().get("filter"))).containsOnly(902L);
        assertThat(canonicalJson.write(target)).contains("datasetId=101");
        assertThat(canonicalJson.write(target)).doesNotContain(":101").doesNotContain(":201");
        assertThatThrownBy(() -> codec.remap(payload(), Map.of(
                new ReportPortableReferenceCodec.ReferenceKey("BI_DATASET_VERSION", 101L), 901L)))
                .hasMessageContaining("missing native report reference");
    }

    @Test
    void rewritesOnlyDeclaredReferenceNodesAcrossEveryDefinitionExpressionBranch() {
        String datasetToken = token("BI_DATASET_VERSION", "sales", "7");
        String metricToken = token("BI_METRIC_VERSION", "sales.total", "3");
        var datasetRef = new ReportPortableReferenceCodec.ReferenceKey("BI_DATASET_VERSION", 101L);
        var metricRef = new ReportPortableReferenceCodec.ReferenceKey("BI_METRIC_VERSION", 201L);

        String portable = codec.export(payload(), Map.of(
                datasetRef, datasetToken,
                metricRef, metricToken));
        ReportDefinitionPayload target = codec.materialize(portable, Map.of(
                datasetToken, 901L,
                metricToken, 902L));

        assertThat(target.datasets().getFirst().datasetVersionId()).isEqualTo(901L);
        assertThat(metricVersions(target.datasets().getFirst().parameterBindings().get("filter")))
                .containsOnly(902L);
        assertThat(canonicalJson.write(target)).contains("datasetId=101");
        assertThat(canonicalJson.write(target)).doesNotContain(":101").doesNotContain(":201");
    }

    @Test
    void rejectsMissingMappingsUnknownNodesAndNonProtocolFields() {
        String datasetToken = token("BI_DATASET_VERSION", "sales", "7");
        String metricToken = token("BI_METRIC_VERSION", "sales.total", "3");
        String portable = codec.export(payload(), Map.of(
                new ReportPortableReferenceCodec.ReferenceKey("BI_DATASET_VERSION", 101L), datasetToken,
                new ReportPortableReferenceCodec.ReferenceKey("BI_METRIC_VERSION", 201L), metricToken));

        assertThatThrownBy(() -> codec.materialize(portable, Map.of(datasetToken, 901L)))
                .hasMessageContaining("missing positive target ID");

        ObjectNode extra = (ObjectNode) canonicalJson.readTree(portable).deepCopy();
        ((ObjectNode) extra.get("definition")).put("createdBy", 77L);
        assertThatThrownBy(() -> codec.materialize(canonicalJson.write(extra), Map.of(
                datasetToken, 901L, metricToken, 902L)))
                .hasMessageContaining("unsupported field: createdBy");

        ObjectNode unknown = (ObjectNode) canonicalJson.readTree(portable).deepCopy();
        ObjectNode expression = (ObjectNode) unknown.at("/definition/datasets/0/parameterBindings/filter");
        expression.put("type", "UNKNOWN");
        assertThatThrownBy(() -> codec.materialize(canonicalJson.write(unknown), Map.of(
                datasetToken, 901L, metricToken, 902L)))
                .hasMessageContaining("unsupported report expression subtype");
    }

    @Test
    void rejectsHostCredentialAndAppFieldsAtEveryProtocolBoundary() {
        String datasetToken = token("BI_DATASET_VERSION", "sales", "7");
        String metricToken = token("BI_METRIC_VERSION", "sales.total", "3");
        String portable = codec.export(payload(), Map.of(
                new ReportPortableReferenceCodec.ReferenceKey("BI_DATASET_VERSION", 101L), datasetToken,
                new ReportPortableReferenceCodec.ReferenceKey("BI_METRIC_VERSION", 201L), metricToken));
        for (String field : List.of("host", "credentialEnvelope", "appId")) {
            ObjectNode tampered = (ObjectNode) canonicalJson.readTree(portable).deepCopy();
            tampered.put(field, "forged");
            assertThatThrownBy(() -> codec.materialize(canonicalJson.write(tampered), Map.of(
                    datasetToken, 901L, metricToken, 902L)))
                    .hasMessageContaining("unsupported field: " + field);
        }

        String globalDatasetToken = datasetToken.replace(
                "\"metadataScope\":\"APP\"", "\"metadataScope\":\"GLOBAL\"");
        assertThatThrownBy(() -> codec.export(payload(), Map.of(
                new ReportPortableReferenceCodec.ReferenceKey(
                        "BI_DATASET_VERSION", 101L), globalDatasetToken,
                new ReportPortableReferenceCodec.ReferenceKey(
                        "BI_METRIC_VERSION", 201L), metricToken)))
                .hasMessageContaining("must use APP scope");
    }

    private String token(String type, String code, String version) {
        var key = new java.util.LinkedHashMap<String,Object>();
        key.put("resourceType",type);
        key.put("metadataScope","APP");
        key.put("appCode","platform");
        key.put("tenantCode",null);
        key.put("resourceCode",code);
        return canonicalJson.write(Map.of(
                "key", key,
                "originDomain", "source.example",
                "version", version,
                "portableDigest", "a".repeat(64)));
    }

    private static ReportDefinitionPayload payload() {
        ReportExpression expression = new ReportExpression.FunctionCall("COALESCE", List.of(
                new ReportExpression.Unary(ReportUnaryOperator.NEGATE,
                        new ReportExpression.MetricRef(null, 201L)),
                new ReportExpression.Binary(ReportBinaryOperator.ADD,
                        new ReportExpression.Literal(ReportScalar.number("1")),
                        new ReportExpression.ParameterRef("period")),
                new ReportExpression.Conditional(
                        new ReportExpression.CellRef("literal_cell"),
                        new ReportExpression.RowFieldRef("sales_lines", "amount"),
                        new ReportExpression.DatasetFieldRef("sales", "amount")),
                new ReportExpression.Aggregate(ReportAggregateOperation.SUM,
                        ReportAggregateScope.DATASET, new ReportExpression.MetricRef(null, 201L)),
                new ReportExpression.Lookup("sales", "id", "amount",
                        new ReportExpression.MetricRef(null, 201L),
                        new ReportExpression.Literal(ReportScalar.number("0")))));
        ReportDatasetBinding dataset = new ReportDatasetBinding(
                "sales", 101L, Map.of("filter", expression),
                List.of("id", "amount"), List.of(), Set.of("id"), 100);
        ReportCellDefinition literal = new ReportCellDefinition(
                "literal_cell", new ReportCellPosition("sheet", 0, 0),
                ReportCellKind.VALUE, ReportValueType.TEXT, null,
                ReportScalar.text("datasetId=101"), null,
                new ReportCellStyle(null, null, false, false, null, null, null, null, true));
        return new ReportDefinitionPayload(
                1, "Portable report", List.of(), List.of(dataset),
                new ReportWorkbook(List.of(new ReportSheetDefinition(
                        "sheet", "Sheet", List.of(literal), List.of(), List.of()))),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
    }

    private static Set<Long> metricVersions(ReportExpression expression) {
        java.util.LinkedHashSet<Long> versions = new java.util.LinkedHashSet<>();
        collectMetrics(expression, versions);
        return versions;
    }

    private static void collectMetrics(ReportExpression expression, Set<Long> versions) {
        if (expression instanceof ReportExpression.MetricRef metric) {
            versions.add(metric.metricVersionId());
        } else if (expression instanceof ReportExpression.Unary unary) {
            collectMetrics(unary.operand(), versions);
        } else if (expression instanceof ReportExpression.Binary binary) {
            collectMetrics(binary.left(), versions);
            collectMetrics(binary.right(), versions);
        } else if (expression instanceof ReportExpression.FunctionCall call) {
            call.arguments().forEach(item -> collectMetrics(item, versions));
        } else if (expression instanceof ReportExpression.Conditional conditional) {
            collectMetrics(conditional.condition(), versions);
            collectMetrics(conditional.whenTrue(), versions);
            collectMetrics(conditional.whenFalse(), versions);
        } else if (expression instanceof ReportExpression.Aggregate aggregate) {
            collectMetrics(aggregate.expression(), versions);
        } else if (expression instanceof ReportExpression.Lookup lookup) {
            collectMetrics(lookup.key(), versions);
            if (lookup.defaultValue() != null) {
                collectMetrics(lookup.defaultValue(), versions);
            }
        }
    }
}
