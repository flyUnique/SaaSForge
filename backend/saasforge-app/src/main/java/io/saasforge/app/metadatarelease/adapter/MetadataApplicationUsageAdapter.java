package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Read-only cross-module reference projection. Writers serialize on the referenced stable resource rows. */
public final class MetadataApplicationUsageAdapter implements MetadataApplicationUsagePort {
    private final NamedParameterJdbcTemplate jdbc;
    public MetadataApplicationUsageAdapter(DataSource source) { jdbc = new NamedParameterJdbcTemplate(source); }

    public void requireRestorable(ReleaseAccess access, List<RevertItemPlan> items) {
        var changed = items.stream().filter(i -> i.applied().plan().action() != Action.REUSE
                && withdraws(i.restoreTarget())).map(RevertItemPlan::applied).toList();
        if (changed.isEmpty()) return;
        var parameters = new MapSqlParameterSource("appId", access.appId());
        // Restoring disabled state affects every native version of the stable resource.
        // SEALED versions retain their separate installation binding and do not depend on local enabled heads.
        var queryRoots = resourceFilter(changed, "EXCHANGE_QUERY_VERSION", "q.id", "queries", parameters);
        var q = "dv.exchange_query_version_id in (select qv.id from exchange_query_version qv join exchange_query q on q.id=qv.query_id"
                + " where q.app_id=:appId and qv.status in ('PUBLISHED','ARCHIVED') and " + queryRoots + ")";
        var d = resourceFilter(changed, "BI_DATASET_VERSION", "dv.dataset_id", "datasets", parameters);
        var m = resourceFilter(changed, "BI_METRIC_VERSION", "mv.metric_id", "metrics", parameters);
        var r = resourceFilter(changed, "REPORT_VERSION", "rv.report_definition_id", "reports", parameters);
        String datasetUse = "select dv.id from bi_dataset_version dv where dv.app_id=:appId and dv.status in ('PUBLISHED','ARCHIVED') and (" + d + " or " + q + ")";
        String metricUse = "select mv.id from bi_metric_version mv where mv.app_id=:appId and mv.status in ('PUBLISHED','ARCHIVED') and (" + m + " or mv.dataset_version_id in (" + datasetUse + "))";
        String chartUse = "select cv.id from bi_chart_version cv where cv.app_id=:appId and (cv.dataset_version_id in (" + datasetUse
                + ") or exists (select 1 from bi_chart_metric_binding mb where mb.app_id=cv.app_id and mb.chart_version_id=cv.id and mb.metric_version_id in (" + metricUse + ")))";
        String reportUse = "select rv.id from report_version rv where rv.app_id=:appId and rv.status in ('PUBLISHED','ARCHIVED') and (" + r
                + " or exists (select 1 from report_version_dependency rd where rd.app_id=rv.app_id and rd.report_version_id=rv.id and ((rd.dependency_type='BI_DATASET_VERSION' and rd.dependency_resource_id in ("
                + datasetUse + ")) or (rd.dependency_type='BI_METRIC_VERSION' and rd.dependency_resource_id in (" + metricUse + ")))))";
        List<String> queries = new ArrayList<>();
        String ownDatasets = exclude(changed, "BI_DATASET_VERSION", "v.id", "ownDatasets", parameters);
        String ownMetrics = exclude(changed, "BI_METRIC_VERSION", "v.id", "ownMetrics", parameters);
        String ownReports = exclude(changed, "REPORT_VERSION", "v.id", "ownReports", parameters);
        String ownDimensions = exclude(changed, "BI_DIMENSION", "v.id", "ownDimensions", parameters);
        String ownCharts = exclude(changed, "BI_CHART", "v.id", "ownCharts", parameters);
        String ownDashboards = exclude(changed, "BI_DASHBOARD", "b.current_published_version_id", "ownDashboards", parameters);
        queries.add("select 'DATASET' as type, b.id from bi_dataset b join bi_dataset_version v on v.app_id=b.app_id and v.id=b.current_published_version_id where b.app_id=:appId and v.status='PUBLISHED' and " + ownDatasets + " and v.id in (" + datasetUse + ")");
        queries.add("select 'METRIC' as type, b.id from bi_metric b join bi_metric_version v on v.app_id=b.app_id and v.id=b.current_published_version_id where b.app_id=:appId and v.status='PUBLISHED' and " + ownMetrics + " and v.id in (" + metricUse + ")");
        queries.add("select 'DIMENSION' as type, b.id from bi_dimension b join bi_dimension_version v on v.app_id=b.app_id and v.id=b.current_published_version_id where b.app_id=:appId and v.status='PUBLISHED' and " + ownDimensions + " and v.dataset_version_id in (" + datasetUse + ")");
        queries.add("select 'CHART' as type, b.id from bi_chart b join bi_chart_version v on v.app_id=b.app_id and v.id=b.current_published_version_id where b.app_id=:appId and v.status='PUBLISHED' and " + ownCharts + " and v.id in (" + chartUse + ")");
        queries.add("select 'DASHBOARD' as type, b.id from bi_dashboard b join bi_dashboard_widget w on w.app_id=b.app_id and w.dashboard_version_id=b.current_published_version_id where b.app_id=:appId and " + ownDashboards + " and w.chart_version_id in (" + chartUse + ")");
        queries.add("select 'REPORT' as type, b.id from report_definition b join report_version v on v.app_id=b.app_id and v.id=b.current_published_version_id where b.app_id=:appId and v.status='PUBLISHED' and " + ownReports + " and v.id in (" + reportUse + ")");
        queries.add("select 'EXECUTION' as type, e.id from report_execution e where e.source_app_id=:appId and e.status in ('QUEUED','RUNNING') and e.report_version_id in (" + reportUse + ")");
        queries.add("select 'SCHEDULE' as type, s.id from report_schedule s where s.source_app_id=:appId and s.status='ENABLED' and s.report_version_id in (" + reportUse + ")");
        var conflicts = jdbc.query("select distinct type, id from (" + String.join(" union all ", queries) + ") usages order by type, id limit 1001",
                parameters, (row, index) -> Map.of("type", row.getString("type"), "id", row.getString("id"),
                        "path", "$.references." + row.getString("type") + "[" + row.getString("id") + "]"));
        if (!conflicts.isEmpty()) throw new ApplicationException(ErrorType.CONFLICT, "METADATA_APPLICATION_REFERENCED",
                "正式版本仍被使用，请先处理引用后再撤回", Map.of("references", conflicts.subList(0, Math.min(1000, conflicts.size())), "truncated", conflicts.size() > 1000));
    }
    private static boolean withdraws(TargetHead target) {
        if (!(target instanceof ExistingHead existing)) return true;
        try {
            var state = new tools.jackson.databind.json.JsonMapper().readTree(existing.stateJson());
            return !state.path("enabled").asBoolean(false) || state.path("currentPublishedVersionId").isNull();
        } catch (tools.jackson.core.JacksonException failure) {
            throw new IllegalArgumentException("METADATA_APPLICATION_NATIVE_STATE_INVALID", failure);
        }
    }
    private static String resourceFilter(List<AppliedItem> items, String type, String column, String name, MapSqlParameterSource parameters) {
        var ids = items.stream().filter(i -> i.plan().key().resourceType().equals(type))
                .map(i -> i.nativeVersion().resourceId()).distinct().toList();
        if (ids.isEmpty()) return "false";
        parameters.addValue(name, ids);
        return column + " in (:" + name + ")";
    }
    private static String filter(List<AppliedItem> items, String type, String column, String name, MapSqlParameterSource parameters) {
        var ids = items.stream().filter(i -> i.plan().key().resourceType().equals(type)).map(i -> i.nativeVersion().versionId()).distinct().toList();
        if (ids.isEmpty()) return "false";
        parameters.addValue(name, ids);
        return column + " in (:" + name + ")";
    }
    private static String exclude(List<AppliedItem> items, String type, String column, String name, MapSqlParameterSource parameters) {
        return "not (" + filter(items, type, column, name, parameters) + ")";
    }
}
