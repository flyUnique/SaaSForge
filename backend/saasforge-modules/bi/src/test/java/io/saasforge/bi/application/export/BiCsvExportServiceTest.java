package io.saasforge.bi.application.export;

import io.saasforge.bi.application.chart.BiChartColumn;
import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.chart.BiChartSeries;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiWidgetResult;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiCsvExportServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-13T08:00:00Z");
    private static final Duration VALIDITY = Duration.ofHours(1);

    private final PublishedDashboardQueryService dashboardQueryService =
            mock(PublishedDashboardQueryService.class);
    private final BiExportFilePort filePort = mock(BiExportFilePort.class);
    private final BiCsvExportService exporter = new BiCsvExportService(
            dashboardQueryService, filePort,
           Clock.fixed(NOW, ZoneOffset.UTC), VALIDITY);

    @Test
    void csvExportUsesShapedWidgetColumnsAndProtectsSpreadsheetFormulaCells() throws Exception {
        SecurityContext context = viewer(
                "bi:dashboard:view", "bi:dashboard:extra", "bi:dashboard:export");
        BiDashboardQueryCommand command = new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false);
        when(dashboardQueryService.query(context, command)).thenReturn(result(
                "sales",
                new BiChartData(
                        List.of(
                                new BiChartColumn("name", "Name", BiScalarType.STRING, "dimension"),
                                new BiChartColumn("amount", "Amount", BiScalarType.DECIMAL, "metric")),
                        List.of(),
                        List.of(),
                        List.of(Map.of(
                                "name", new BiScalar(BiScalarType.STRING, "=cmd|'/C calc'!A0"),
                                "amount", new BiScalar(
                                        BiScalarType.DECIMAL, new BigDecimal("12.30")))),
                        Map.of())));
        var output = ArgumentCaptor.forClass(BiCsvExportService.AcceptedCsv.class);
        var content = ArgumentCaptor.forClass(InputStream.class);
        when(filePort.createCsv(output.capture(), content.capture())).thenReturn("FILE-1");

        BiExportFileReference reference = exporter.export(context, command);

        assertThat(reference.fileCode()).isEqualTo("FILE-1");
        assertThat(reference.bizType()).isEqualTo("BI_DASHBOARD_EXPORT");
        var accepted = output.getValue();
        assertThat(accepted.viewer()).isEqualTo(context);
        assertThat(accepted.dashboardCode()).isEqualTo("TEST_DASHBOARD");
        assertThat(accepted.revision()).isEqualTo(3);
        assertThat(accepted.widgetKey()).isEqualTo("sales");
        assertThat(reference.bizId()).isEqualTo(accepted.binding().encode());
        assertThat(new String(content.getValue().readAllBytes(), StandardCharsets.UTF_8))
                .isEqualTo("Name,Amount\r\n\"'=cmd|'/C calc'!A0\",12.30\r\n");
        assertThat(BiExportBindingRef.decode(reference.bizId()))
                .isEqualTo(new BiExportBindingRef(
                        100L, PrincipalType.SYS_USER, 17L, NOW.plus(VALIDITY)));
    }

    @Test
    void exportRequiresExportPermissionBeforeRunningDashboardQuery() {
        SecurityContext context = viewer("bi:dashboard:view", "bi:dashboard:extra");
        BiDashboardQueryCommand command = new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false);

        assertThatThrownBy(() -> exporter.export(context, command))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_PERMISSION_DENIED");

        verify(dashboardQueryService, never()).query(context, command);
        verify(filePort, never()).createCsv(any(), any());
    }

    @Test
    void exportRejectsMultiWidgetRequestsAndRevisionDriftWithoutCreatingAFile() {
        SecurityContext context = viewer(
                "bi:dashboard:view", "bi:dashboard:extra", "bi:dashboard:export");
        BiDashboardQueryCommand twoWidgets = new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of(), Set.of("sales", "profit"), false);

        assertThatThrownBy(() -> exporter.export(context, twoWidgets))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_EXPORT_WIDGET_INVALID");

        BiDashboardQueryCommand stale = new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false);
        when(dashboardQueryService.query(context, stale)).thenReturn(new BiDashboardQueryResult(
                100L, 4, List.of(BiWidgetResult.success("sales", BiChartData.empty(), false, NOW)),
                NOW, NOW, "trace-bi"));

        assertThatThrownBy(() -> exporter.export(context, stale))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DASHBOARD_REVISION_CHANGED");

        verify(filePort, never()).createCsv(any(), any());
    }

    @Test
    void exportRequiresExactRevisionBeforeRunningDashboardQuery() {
        SecurityContext context = viewer(
                "bi:dashboard:view", "bi:dashboard:extra", "bi:dashboard:export");
        BiDashboardQueryCommand missingRevision = new BiDashboardQueryCommand(
                "TEST_DASHBOARD", null, Map.of(), Set.of("sales"), false);

        assertThatThrownBy(() -> exporter.export(context, missingRevision))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DASHBOARD_REVISION_REQUIRED");

        verify(dashboardQueryService, never()).query(context, missingRevision);
    }

    @Test
    void csvWriterExportsKpiMetricsAndSeriesChartsWithoutRawRows() {
        BiChartData kpi = new BiChartData(
                List.of(), List.of(), List.of(), List.of(),
                Map.of("revenue", new BigDecimal("1200.50")));
        assertThat(new String(exporter.write(kpi), StandardCharsets.UTF_8))
                .isEqualTo("Metric,Value\r\nrevenue,1200.50\r\n");

        BiChartData bar = new BiChartData(
                List.of(), List.of("HK", "SG"),
                List.of(
                        new BiChartSeries("actual", "Actual", List.of(
                                new BigDecimal("10"), new BigDecimal("20"))),
                        new BiChartSeries("forecast", "Forecast", List.of(
                                new BigDecimal("11"), new BigDecimal("21")))),
                List.of(Map.of(
                        "raw_hidden", new BiScalar(BiScalarType.STRING, "must not leak"))),
                Map.of());

        assertThat(new String(exporter.write(bar), StandardCharsets.UTF_8))
                .isEqualTo("Category,Actual,Forecast\r\nHK,10,11\r\nSG,20,21\r\n");
    }

    private static BiDashboardQueryResult result(String widgetKey, BiChartData data) {
        return new BiDashboardQueryResult(
                100L, 3, List.of(BiWidgetResult.success(widgetKey, data, false, NOW)),
                NOW, NOW, "trace-bi");
    }

    private static SecurityContext viewer(String... permissions) {
        return new SecurityContext(
                new TenantContext(9L, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "Viewer", "INTERNAL"),
                Set.of("BI_VIEWER"),
                Set.of(permissions),
                List.of(),
                "trace-bi");
    }
}
