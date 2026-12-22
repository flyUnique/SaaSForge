package io.saasforge.reporting.adapter.bi;

import io.saasforge.bi.application.dataset.PublishedBiDatasetContract;
import io.saasforge.bi.application.dataset.PublishedBiDatasetReadResult;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.reporting.application.port.ReportDatasetParameterContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verify;

class BiReportReadAdapterTest {

    @Test
    void installedDatasetUsesAcceptedReportsFixedEnvironmentBinding() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        ReportDatasetReleasePort releases = mock(ReportDatasetReleasePort.class);
        SecurityContext context = context();
        when(releases.resolve(context, 700L, 101L)).thenReturn(
                new ReportDatasetReleasePort.DatasetBinding(800L, "e".repeat(64)));
        when(reads.loadReleaseDataset(context, 800L, "e".repeat(64), 101L,
                Map.of(), false, 25, false)).thenReturn(new PublishedBiDatasetReadResult(
                datasetVersion(), new BiDatasetQueryResult(List.of("amount"), List.of(), Instant.EPOCH),
                false, Instant.EPOCH, new BiDatasetExecutionStamp("d".repeat(64))));
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads,
                new tools.jackson.databind.json.JsonMapper(), () -> releases);

        assertThat(adapter.loadPinnedDataset(context,
                new ReportDatasetLoadRequest(101L, Map.of(), false, 25, 700L))
                .table().rows()).isEmpty();

        verify(reads).loadReleaseDataset(context, 800L, "e".repeat(64), 101L,
                Map.of(), false, 25, false);
        verifyNoMoreInteractions(reads);
    }

    @Test
    void localBaselineUsesNativePinnedDatasetDespiteHavingReleaseBinding() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        ReportDatasetReleasePort releases = mock(ReportDatasetReleasePort.class);
        SecurityContext context = context();
        var dataset = datasetVersion();
        when(releases.resolve(context, 700L, 101L)).thenReturn(ReportDatasetReleasePort.DatasetBinding.local(101L, dataset.contentDigest()));
        when(reads.loadPinnedDataset(context, 101L, Map.of(), false, 25)).thenReturn(new PublishedBiDatasetReadResult(
                dataset, new BiDatasetQueryResult(List.of("amount"), List.of(), Instant.EPOCH), false, Instant.EPOCH,
                new BiDatasetExecutionStamp("d".repeat(64))));
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper(), () -> releases);
        adapter.loadPinnedDataset(context, new ReportDatasetLoadRequest(101L, Map.of(), false, 25, 700L));
        verify(reads).loadPinnedDataset(context, 101L, Map.of(), false, 25);
        verifyNoMoreInteractions(reads);
    }

    @Test
    void installedDatasetDoesNotFallBackToLocalPublicationWithoutReleaseResolver() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads,
                new tools.jackson.databind.json.JsonMapper());
        assertThatThrownBy(() -> adapter.loadPinnedDataset(context(),
                new ReportDatasetLoadRequest(101L, Map.of(), false, 25, 700L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
        verifyNoMoreInteractions(reads);
    }

    @Test
    void mapsPublishedDatasetSchemaAndGovernedMaxRowsForCompilation() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.resolveDatasetForReporting(any(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PublishedBiDatasetContract(10L, "SALES", "Sales", 101L,
                        3, "a".repeat(64), 250, List.of(
                        new PublishedBiDatasetContract.InputParameter(
                                "reported_at", "INSTANT", true)), List.of(
                        new PublishedBiDatasetContract.OutputField("amount", "decimal"),
                        new PublishedBiDatasetContract.OutputField("customer", "string"))));

        ReportDatasetContract contract = adapter.resolveDatasetForCompilation(context(), 101L, ReportDependencyResolutionMode.INSPECT);

        assertThat(contract.maximumRows()).isEqualTo(250);
        assertThat(contract.outputFields())
                .extracting(field -> field.fieldKey() + ":" + field.valueType())
                .containsExactly("amount:" + ReportValueType.NUMBER, "customer:" + ReportValueType.TEXT);
        assertThat(contract.inputParameters()).containsExactly(new ReportDatasetParameterContract(
                "reported_at", ReportValueType.DATETIME, true));
    }

    @Test
    void mapsExactArchivedDatasetContractForExecutionVerification() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.verifyDatasetVersionForReporting(any(), org.mockito.ArgumentMatchers.eq(100L)))
                .thenReturn(new PublishedBiDatasetContract(10L, "SALES", "Sales", 100L,
                        2, "a".repeat(64), 250, List.of(), List.of(
                        new PublishedBiDatasetContract.OutputField("amount", "decimal"))));

        ReportDatasetContract contract = adapter.verifyDatasetVersionForExecution(context(), 100L);

        assertThat(contract.datasetVersionId()).isEqualTo(100L);
        assertThat(contract.revisionNo()).isEqualTo(2);
        assertThat(contract.contentDigest()).isEqualTo("a".repeat(64));
    }

    @Test
    void mapsBiScalarsWithoutFloatingPointConversion() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.loadPinnedDataset(any(), org.mockito.ArgumentMatchers.eq(101L), any(),
                org.mockito.ArgumentMatchers.eq(false))).thenReturn(new PublishedBiDatasetReadResult(
                datasetVersion(), new BiDatasetQueryResult(List.of("amount"), List.of(
                new BiDatasetRow(Map.of("amount", new BiScalar(
                        BiScalarType.DECIMAL, new BigDecimal("19.90"))))), Instant.EPOCH),
                false, Instant.EPOCH, new BiDatasetExecutionStamp("d".repeat(64))));

        ReportDatasetLoadResult result = adapter.loadPinnedDataset(context(),
                new ReportDatasetLoadRequest(101L, Map.of(), false));

        assertThat(result.table().rows().getFirst().values().get("amount"))
                .isEqualTo(ReportScalar.number("19.90"));
    }

    @Test
    void malformedPublishedSchemaUsesTheReportDomainError() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.loadPinnedDataset(any(), org.mockito.ArgumentMatchers.eq(101L), any(),
                org.mockito.ArgumentMatchers.eq(false))).thenReturn(new PublishedBiDatasetReadResult(
                datasetVersion("{"), new BiDatasetQueryResult(List.of("amount"), List.of(), Instant.EPOCH),
                false, Instant.EPOCH, new BiDatasetExecutionStamp("d".repeat(64))));

        assertThatThrownBy(() -> adapter.loadPinnedDataset(context(),
                new ReportDatasetLoadRequest(101L, Map.of(), false)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Published BI Dataset result is invalid");
    }

    @Test
    void boundedDatasetUsesExplicitPublishedReadBudget() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.loadPinnedDataset(any(), org.mockito.ArgumentMatchers.eq(101L), any(),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.eq(2)))
                .thenReturn(new PublishedBiDatasetReadResult(datasetVersion(),
                        new BiDatasetQueryResult(List.of("amount"), List.of(), Instant.EPOCH),
                        false, Instant.EPOCH, new BiDatasetExecutionStamp("d".repeat(64))));

        assertThat(adapter.loadPinnedDataset(context(),
                new ReportDatasetLoadRequest(101L, Map.of(), false, 2)).table().rows()).isEmpty();
    }

    @Test
    void mapsEveryDeclaredBiScalarTypeLosslessly() {
        PublishedBiReadService reads = mock(PublishedBiReadService.class);
        BiReportReadAdapter adapter = new BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper());
        when(reads.loadPinnedDataset(any(), org.mockito.ArgumentMatchers.eq(101L), any(),
                org.mockito.ArgumentMatchers.eq(false))).thenReturn(new PublishedBiDatasetReadResult(
                datasetVersion("["
                        + "{\"name\":\"text\",\"type\":\"string\"},"
                        + "{\"name\":\"flag\",\"type\":\"boolean\"},"
                        + "{\"name\":\"count\",\"type\":\"integer\"},"
                        + "{\"name\":\"day\",\"type\":\"date\"},"
                        + "{\"name\":\"at\",\"type\":\"datetime\"},"
                        + "{\"name\":\"empty\",\"type\":\"decimal\"}]"),
                new BiDatasetQueryResult(
                        List.of("text", "flag", "count", "day", "at", "empty"),
                        List.of(new BiDatasetRow(Map.of(
                                "text", new BiScalar(BiScalarType.STRING, "ok"),
                                "flag", new BiScalar(BiScalarType.BOOLEAN, true),
                                "count", new BiScalar(BiScalarType.INTEGER, 7L),
                                "day", new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-08-21")),
                                "at", new BiScalar(BiScalarType.INSTANT, Instant.EPOCH),
                                "empty", new BiScalar(BiScalarType.NULL, null)))), Instant.EPOCH),
                false, Instant.EPOCH, new BiDatasetExecutionStamp("d".repeat(64))));

        ReportDatasetLoadResult result = adapter.loadPinnedDataset(context(),
                new ReportDatasetLoadRequest(101L, Map.of(), false));

        assertThat(result.table().rows().getFirst().values()).containsEntry(
                "count", ReportScalar.number("7"));
        assertThat(result.table().rows().getFirst().values()).containsEntry(
                "empty", ReportScalar.nullValue());
    }

    private static BiDatasetVersion datasetVersion() {
        return datasetVersion("[{\"name\":\"amount\",\"type\":\"decimal\"}]");
    }

    private static BiDatasetVersion datasetVersion(String outputSchema) {
        return BiDatasetVersion.draft(101L, 1L, 10L, 1, new io.saasforge.bi.application.port.BiPublishedQuery(20L, "Q", 21L, 1, "a".repeat(64), 30L, 31L, "b".repeat(64), "{\"type\":\"object\"}", outputSchema, 100, 10, "report:read", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64)), List.of(),
                100, 10, 180, 7L, Instant.EPOCH);
    }

    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(2L, "tenant", "ADMIN", "Tenant", 1L),
                new AppContext(1L, "app-one", "App One", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Designer", "INTERNAL"), Set.of(), Set.of(), List.of(), "t");
    }
}
