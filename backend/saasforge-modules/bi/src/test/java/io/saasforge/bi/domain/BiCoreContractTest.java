package io.saasforge.bi.domain;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiCoreContractTest {

    private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");
    private static final String DIGEST = "a".repeat(64);

    @Test
    void stableResourcesStartDisabledAndHaveNoPublishedPointer() {
        BiDataset dataset = BiDataset.create(
                11L, 1L, "TEST_DATASET", "Test Dataset", null, 9L, NOW);
        BiDimension dimension = BiDimension.create(
                12L, 1L, 11L, "CREATED_DATE", "Created date", null, 9L, NOW);
        BiMetric metric = BiMetric.create(
                13L, 1L, 11L, "TOTAL", "Total", null, 9L, NOW);
        BiChart chart = BiChart.create(
                14L, 1L, "TOTAL_CHART", "Total chart", null, 9L, NOW);
        BiDashboard dashboard = BiDashboard.create(
                15L, 1L, "OVERVIEW", "Overview", null, 9L, NOW);

        assertNewResource(dataset.enabled(), dataset.currentPublishedVersionId(), dataset.versionNo());
        assertNewResource(dimension.enabled(), dimension.currentPublishedVersionId(), dimension.versionNo());
        assertNewResource(metric.enabled(), metric.currentPublishedVersionId(), metric.versionNo());
        assertNewResource(chart.enabled(), chart.currentPublishedVersionId(), chart.versionNo());
        assertNewResource(dashboard.enabled(), dashboard.currentPublishedVersionId(), dashboard.versionNo());
        assertThat(dashboard.isDefault()).isFalse();
        assertThat(dashboard.displayOrder()).isZero();
    }

    @Test
    void stableResourcesRejectInvalidIdentityAndEnvironmentDependentText() {
        assertThatThrownBy(() -> BiDataset.create(
                11L, 1L, "bad-code", "Test Dataset", null, 9L, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("code must contain only uppercase letters, digits, and underscores");
        assertThatThrownBy(() -> BiDataset.create(
                11L, 1L, "TEST_DATASET", " ", null, 9L, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("name must not be blank");
    }

    @Test
    void stableResourcesContainAppMetadataButNoTenantRuntimeState() {
        assertThat(List.of(
                BiDataset.class,
                BiDimension.class,
                BiMetric.class,
                BiChart.class,
                BiDashboard.class
        )).allSatisfy(type -> assertThat(type.getRecordComponents())
                .extracting(component -> component.getName().toLowerCase())
                .noneMatch(name -> name.contains("tenant")));
    }

    @Test
    void contentDigestCanonicalizesMapOrderButPreservesOrderedChildren() {
        Map<String, Object> firstMap = new LinkedHashMap<>();
        firstMap.put("name", "overview");
        firstMap.put("enabled", true);
        Map<String, Object> secondMap = new LinkedHashMap<>();
        secondMap.put("enabled", true);
        secondMap.put("name", "overview");

        assertThat(BiContentDigest.sha256(firstMap))
                .isEqualTo(BiContentDigest.sha256(secondMap));

        String first = BiContentDigest.sha256(Map.of("widgets", List.of("a", "b")));
        String second = BiContentDigest.sha256(Map.of("widgets", List.of("b", "a")));

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void contentDigestUsesExactLocaleIndependentScalarForms() {
        assertThat(BiContentDigest.sha256(Map.of("value", new BigDecimal("1.0"))))
                .isEqualTo(BiContentDigest.sha256(Map.of("value", new BigDecimal("1.00"))));
        assertThat(BiContentDigest.sha256(Map.of("date", LocalDate.parse("2026-08-10"))))
                .hasSize(64)
                .matches("[0-9a-f]{64}");
    }

    @Test
    void contentDigestCanonicalizesAllExactIntegralCarriers() {
        assertThat(List.of(
                BiContentDigest.sha256((byte) 7),
                BiContentDigest.sha256((short) 7),
                BiContentDigest.sha256(7),
                BiContentDigest.sha256(7L),
                BiContentDigest.sha256(BigInteger.valueOf(7))
        )).containsOnly(BiContentDigest.sha256(7L));
    }

    @Test
    void contentDigestRejectsUnsupportedNonFiniteBinaryAndJsonValues() {
        assertThatThrownBy(() -> BiContentDigest.sha256(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiContentDigest.sha256(Float.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiContentDigest.sha256(new byte[]{1, 2}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiContentDigest.sha256(
                JsonNodeFactory.instance.objectNode().put("value", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contentDigestCanonicalizesNullMapValues() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("optional", null);
        first.put("name", "overview");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("name", "overview");
        second.put("optional", null);

        assertThat(BiContentDigest.sha256(first)).isEqualTo(BiContentDigest.sha256(second));
    }

    @Test
    void contentDigestDoesNotDependOnJavaRecordClassNames() {
        record First(String code) { }
        record Second(String code) { }

        assertThat(BiContentDigest.sha256(new First("OVERVIEW")))
                .isEqualTo(BiContentDigest.sha256(new Second("OVERVIEW")));
    }

    @Test
    void versionRejectsStaleValidationAndUnvalidatedPublishedState() {
        BiValidationResult staleValidation = new BiValidationResult(
                true, "b".repeat(64), List.of(), NOW);

        assertThatThrownBy(() -> chartVersion(
                BiVersionStatus.DRAFT, "a".repeat(64), staleValidation))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("validatedDigest must match contentDigest");
        assertThatThrownBy(() -> chartVersion(
                BiVersionStatus.PUBLISHED, "a".repeat(64), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("published or archived version requires successful validation");
    }

    @Test
    void versionAuditRejectsIncompletePublicationAndImpossibleChronology() {
        BiVersionAudit draft = new BiVersionAudit(9L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 9L);
        assertThat(draft.createdBy()).isEqualTo(9L);

        assertThatThrownBy(() -> new BiVersionAudit(9L, null, NOW, NOW.minusSeconds(1), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 9L))
                .hasMessage("updatedAt must not precede createdAt");
        assertThatThrownBy(() -> new BiVersionAudit(9L, 10L, NOW, NOW.plusSeconds(1), NOW.plusSeconds(2), io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 10L))
                .hasMessage("updatedAt must not precede publishedAt");
        assertThatThrownBy(() -> chartVersion(
                BiVersionStatus.PUBLISHED,
                DIGEST,
                new BiValidationResult(true, DIGEST, List.of(), NOW),
                draft))
                .hasMessage("published or archived version requires publication audit");
        assertThatThrownBy(() -> chartVersion(
                BiVersionStatus.DRAFT,
                DIGEST,
                null,
                new BiVersionAudit(9L, 10L, NOW, NOW.plusSeconds(1), NOW.plusSeconds(1), io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 10L)))
                .hasMessage("draft version must not have publication audit");
        assertThatThrownBy(() -> chartVersion(
                BiVersionStatus.PUBLISHED,
                DIGEST,
                new BiValidationResult(true, DIGEST, List.of(), NOW.plusSeconds(2)),
                new BiVersionAudit(9L, 10L, NOW, NOW.plusSeconds(3), NOW.plusSeconds(1), io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 10L)))
                .hasMessage("publishedAt must not precede validatedAt");
    }

    @Test
    void chartBindingsRequireCanonicalListOrderIndependentForEachBindingFamily() {
        assertThatThrownBy(() -> new BiChartVersion(
                1L, 1L, 1L, 1, BiVersionStatus.DRAFT, 1L, BiChartType.TABLE,
                List.of(
                        new BiChartDimensionBinding(
                                11L, BiChartDimensionRole.TABLE_COLUMN, 1, null),
                        new BiChartDimensionBinding(
                                12L, BiChartDimensionRole.TABLE_COLUMN, 0, null)),
                List.of(), null, null,
                new BiChartStyle(false, true, false, List.of(), null), DIGEST, null,
                new BiVersionAudit(1L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1L), 0L))
                .hasMessage("dimensionBindings orderNo must match list index");

        assertThatThrownBy(() -> new BiChartVersion(
                1L, 1L, 1L, 1, BiVersionStatus.DRAFT, 1L, BiChartType.TABLE,
                List.of(),
                List.of(
                        new BiChartMetricBinding(21L, BiChartMetricRole.VALUE, 1),
                        new BiChartMetricBinding(22L, BiChartMetricRole.VALUE, 0)),
                null, null,
                new BiChartStyle(false, true, false, List.of(), null), DIGEST, null,
                new BiVersionAudit(1L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1L), 0L))
                .hasMessage("metricBindings orderNo must match list index");
    }

    @Test
    void validationResultIsStrictlyValidatedOrExplicitlyAbsent() {
        assertThatThrownBy(() -> new BiValidationResult(false, null, List.of(
                new BiValidationIssue("BI_INVALID", "Invalid", null)), NOW))
                .hasMessage("validatedDigest must not be null");
        assertThatThrownBy(() -> new BiValidationResult(false, DIGEST, List.of(
                new BiValidationIssue("BI_INVALID", "Invalid", null)), null))
                .hasMessage("validatedAt must not be null");
        assertThatThrownBy(() -> new BiValidationResult(false, DIGEST, List.of(), NOW))
                .hasMessage("invalid result requires at least one issue");
        assertThatThrownBy(() -> new BiValidationResult(true, DIGEST, List.of(
                new BiValidationIssue("BI_INVALID", "Invalid", null)), NOW))
                .hasMessage("valid result must not contain issues");
    }

    @Test
    void enforcementAndAuditClassificationsAreBounded() {
        assertThat(BiDataScopeEnforcement.values())
                .containsExactly(BiDataScopeEnforcement.DATABASE_POLICY,
                        BiDataScopeEnforcement.SQL_GUARD);
    }

    @Test
    void dashboardWidgetGridBoundsAreOverflowSafe() {
        assertThat(new BiDashboardWidget(
                "edge", 1L, 11, 0, 1, 1, 1, 1, null, true, null).x()).isEqualTo(11);
        assertThatThrownBy(() -> new BiDashboardWidget(
                "overflow", 1L, Integer.MAX_VALUE, 0, 1, 1, 1, 1, null, true, null))
                .hasMessage("widget must fit within 12 columns");
        assertThatThrownBy(() -> new BiDashboardWidget(
                "overflow", 1L, 11, 0, Integer.MAX_VALUE, 1, 1, 1, null, true, null))
                .hasMessage("widget must fit within 12 columns");
    }

    @Test
    void scalarPermitsOnlyExactApprovedCarriers() {
        assertThat(new BiScalar(BiScalarType.NULL, null).value()).isNull();
        assertThat(new BiScalar(BiScalarType.STRING, "HK").value()).isEqualTo("HK");
        assertThat(new BiScalar(BiScalarType.BOOLEAN, true).value()).isEqualTo(true);
        assertThat(new BiScalar(BiScalarType.INTEGER, 7L).value()).isEqualTo(7L);
        assertThat(new BiScalar(BiScalarType.DECIMAL, new BigDecimal("7.10")).value())
                .isEqualTo(new BigDecimal("7.10"));
        assertThat(new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-08-10")).value())
                .isEqualTo(LocalDate.parse("2026-08-10"));
        assertThat(new BiScalar(BiScalarType.INSTANT, NOW).value()).isEqualTo(NOW);

        assertThatThrownBy(() -> new BiScalar(BiScalarType.DECIMAL, 1.5d))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiScalar(BiScalarType.INTEGER, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiScalar(BiScalarType.STRING, List.of("unsafe")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiScalar(BiScalarType.STRING, new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiScalar(BiScalarType.NULL, "not-null"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rowRequestResultAndValidationCollectionsAreImmutableSnapshots() {
        Map<String, BiScalar> values = new LinkedHashMap<>();
        values.put("region", new BiScalar(BiScalarType.STRING, "HK"));
        BiDatasetRow row = new BiDatasetRow(values);
        values.put("region", new BiScalar(BiScalarType.STRING, "SG"));

        Map<String, BiScalar> parameters = new LinkedHashMap<>();
        parameters.put("from", new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")));
        BiDatasetQueryRequest request = new BiDatasetQueryRequest(
                21L, 31L, parameters, 100, 10);
        parameters.clear();

        List<BiDatasetRow> rows = new ArrayList<>(List.of(row));
        BiDatasetQueryResult result = new BiDatasetQueryResult(
                List.of("region"), rows, NOW);
        rows.clear();

        List<BiValidationIssue> issues = new ArrayList<>(List.of(
                new BiValidationIssue("BI_INVALID", "Invalid definition", "widgets[0]")));
        BiValidationResult validation = new BiValidationResult(false, DIGEST, issues, NOW);
        issues.clear();

        assertThat(row.values().get("region").value()).isEqualTo("HK");
        assertThat(request.parameters()).containsOnlyKeys("from");
        assertThat(result.rows()).hasSize(1);
        assertThat(validation.issues()).hasSize(1);
        assertThatThrownBy(() -> row.values().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.rows().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void executionStampAcceptsOnlyAuthoritativeLowercaseSha256Digest() {
        assertThat(new BiDatasetExecutionStamp(DIGEST).digest()).isEqualTo(DIGEST);
        assertThatThrownBy(() -> new BiDatasetExecutionStamp("changed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("digest must be a lowercase SHA-256 value");
    }

    private static void assertNewResource(boolean enabled, Long publishedVersionId, long versionNo) {
        assertThat(enabled).isFalse();
        assertThat(publishedVersionId).isNull();
        assertThat(versionNo).isZero();
    }

    private static BiChartVersion chartVersion(
            BiVersionStatus status,
            String contentDigest,
            BiValidationResult validation
    ) {
        BiVersionAudit audit = status == BiVersionStatus.DRAFT
                ? new BiVersionAudit(1L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1L)
                : new BiVersionAudit(1L, 1L, NOW, NOW, NOW, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 1L);
        return chartVersion(status, contentDigest, validation, audit);
    }

    private static BiChartVersion chartVersion(
            BiVersionStatus status,
            String contentDigest,
            BiValidationResult validation,
            BiVersionAudit audit
    ) {
        return new BiChartVersion(
                1L,
                1L,
                1L,
                1,
                status,
                1L,
                BiChartType.KPI,
                List.of(),
                List.of(),
                null,
                null,
                new BiChartStyle(false, true, false, List.of(), null),
                contentDigest,
                validation,
                audit,
                0
        );
    }
}
