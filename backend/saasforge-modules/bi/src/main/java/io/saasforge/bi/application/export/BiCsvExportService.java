package io.saasforge.bi.application.export;

import io.saasforge.bi.application.chart.BiChartColumn;
import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.chart.BiChartSeries;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiWidgetResult;
import io.saasforge.bi.application.dashboard.BiWidgetStatus;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.security.SecurityContext;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class BiCsvExportService {

    public static final String BIZ_TYPE = "BI_DASHBOARD_EXPORT";
    public static final String BIZ_ROLE = "csv";

    private final PublishedDashboardQueryService dashboardQueryService;
    private final BiExportFilePort filePort;
    private final Clock clock;
    private final Duration validity;

    public BiCsvExportService(
            PublishedDashboardQueryService dashboardQueryService,
            BiExportFilePort filePort,
            Clock clock,
            Duration validity
    ) {
        this.dashboardQueryService = Objects.requireNonNull(
                dashboardQueryService, "dashboardQueryService");
        this.filePort = Objects.requireNonNull(filePort, "filePort");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.validity = Objects.requireNonNull(validity, "validity");
        if (validity.isZero() || validity.isNegative()) {
            throw new IllegalArgumentException("validity must be positive");
        }
    }

    public BiExportFileReference export(
            SecurityContext context,
            BiDashboardQueryCommand command
    ) {
        requireExportPermission(context);
        Objects.requireNonNull(command, "command");
        if (command.widgetKeys().size() != 1) {
            throw new BiRuntimeException(
                    "BI_EXPORT_WIDGET_INVALID", "Exactly one widget is required");
        }
        if (command.expectedRevision() == null) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_REVISION_REQUIRED", "Dashboard revision is required");
        }
        String widgetKey = command.widgetKeys().iterator().next();
        BiDashboardQueryResult result = dashboardQueryService.query(context, command);
        if (result.revisionNo() != command.expectedRevision()) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_REVISION_CHANGED", "Dashboard revision changed");
        }
        BiWidgetResult widget = result.widget(widgetKey);
        if (widget.status() != BiWidgetStatus.SUCCESS && widget.status() != BiWidgetStatus.EMPTY) {
            throw new BiRuntimeException(
                    "BI_WIDGET_QUERY_FAILED", "Widget result is not exportable");
        }
        Instant expiresAt = clock.instant().plus(validity);
        BiExportBindingRef ref = new BiExportBindingRef(
                result.dashboardVersionId(),
                context.actor().actorType(),
                context.actor().actorId(),
                expiresAt);
        byte[] content = write(widget.data());
        var acceptance = new CsvAcceptance(context, command.dashboardCode(), result.revisionNo(), widgetKey,
                ref, content.length, Sha256Digests.bytes(content));
        return new BiExportFileReference(filePort.createCsv(acceptance, new ByteArrayInputStream(content)), BIZ_TYPE, ref.encode());
    }

    /** Evidence minted by this service only, after accepting an actual selected widget result. */
    public sealed interface AcceptedCsv permits CsvAcceptance {
        SecurityContext viewer();
        String dashboardCode();
        int revision();
        String widgetKey();
        BiExportBindingRef binding();
        long sizeBytes();
        String checksumSha256();
    }

    private record CsvAcceptance(SecurityContext viewer, String dashboardCode, int revision, String widgetKey,
                                 BiExportBindingRef binding, long sizeBytes, String checksumSha256) implements AcceptedCsv { }

    public byte[] write(BiChartData data) {
        Objects.requireNonNull(data, "data");
        StringBuilder csv = new StringBuilder();
        List<BiChartColumn> columns = data.columns();
        if (columns.isEmpty() && !data.metrics().isEmpty()) {
            return writeMetrics(csv, data);
        }
        if (columns.isEmpty() && (!data.categories().isEmpty() || !data.series().isEmpty())) {
            return writeSeries(csv, data);
        }
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                csv.append(',');
            }
            appendCell(csv, columns.get(i).label());
        }
        csv.append("\r\n");
        for (Map<String, BiScalar> row : data.rows()) {
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) {
                    csv.append(',');
                }
                appendCell(csv, scalarText(row.get(columns.get(i).key())));
            }
            csv.append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] writeMetrics(StringBuilder csv, BiChartData data) {
        csv.append("Metric,Value\r\n");
        data.metrics().forEach((key, value) -> {
            appendCell(csv, key);
            csv.append(',');
            appendCell(csv, decimalText(value));
            csv.append("\r\n");
        });
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] writeSeries(StringBuilder csv, BiChartData data) {
        csv.append("Category");
        for (BiChartSeries series : data.series()) {
            csv.append(',');
            appendCell(csv, series.name());
        }
        csv.append("\r\n");
        int rowCount = Math.max(
                data.categories().size(),
                data.series().stream().mapToInt(series -> series.values().size()).max().orElse(0));
        for (int row = 0; row < rowCount; row++) {
            appendCell(csv, row < data.categories().size() ? data.categories().get(row) : "");
            for (BiChartSeries series : data.series()) {
                csv.append(',');
                appendCell(csv, row < series.values().size()
                        ? decimalText(series.values().get(row)) : "");
            }
            csv.append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCell(StringBuilder csv, String value) {
        String safe = formulaSafe(value == null ? "" : value);
        boolean quote = safe.indexOf(',') >= 0
                || safe.indexOf('"') >= 0
                || safe.indexOf('\r') >= 0
                || safe.indexOf('\n') >= 0
                || !safe.equals(value);
        if (!quote) {
            csv.append(safe);
            return;
        }
        csv.append('"');
        for (int i = 0; i < safe.length(); i++) {
            char ch = safe.charAt(i);
            if (ch == '"') {
                csv.append('"');
            }
            csv.append(ch);
        }
        csv.append('"');
    }

    private static String formulaSafe(String value) {
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r') {
            return "'" + value;
        }
        return value;
    }

    private static String scalarText(BiScalar scalar) {
        if (scalar == null || scalar.value() == null) {
            return "";
        }
        Object value = scalar.value();
        if (value instanceof BigDecimal decimal) {
            return decimalText(decimal);
        }
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        return value.toString();
    }

    private static String decimalText(BigDecimal value) {
        return value == null ? "" : value.toString();
    }

    static void requireExportPermission(SecurityContext context) {
        if (context == null || !context.hasPermission("bi:dashboard:export")) {
            throw new BiRuntimeException("BI_PERMISSION_DENIED", "BI permission denied");
        }
    }
}
