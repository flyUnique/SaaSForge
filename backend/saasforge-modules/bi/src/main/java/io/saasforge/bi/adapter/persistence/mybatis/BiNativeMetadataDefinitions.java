package io.saasforge.bi.adapter.persistence.mybatis;

import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionEntity;
import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class BiNativeMetadataDefinitions {
    private BiNativeMetadataDefinitions() { }
    public static final NativeMetadataContentDefinition<BiDatasetVersionEntity> BI_DATASET_VERSION = NativeMetadataContentDefinition.create(
            "BI_DATASET_VERSION", "BI 数据集定义", List.of(new MetadataBodyField<>("parameter_schema_snapshot", BiDatasetVersionEntity::getParameterSchemaSnapshot, BiDatasetVersionEntity::setParameterSchemaSnapshot),
                    new MetadataBodyField<>("output_schema_snapshot", BiDatasetVersionEntity::getOutputSchemaSnapshot, BiDatasetVersionEntity::setOutputSchemaSnapshot),
                    new MetadataBodyField<>("parameter_binding_payload", BiDatasetVersionEntity::getParameterBindingPayload, BiDatasetVersionEntity::setParameterBindingPayload)), row -> {
                if (row.getAppId() == null || row.getDatasetId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(), "BI_DATASET_VERSION",
                        row.getDatasetId().toString()), row.getId(), Long.toString(row.getVersionNo()), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<BiDimensionVersionEntity> BI_DIMENSION = NativeMetadataContentDefinition.create(
            "BI_DIMENSION", "BI 维度定义", List.of(new MetadataBodyField<>("time_granularity_payload", BiDimensionVersionEntity::getTimeGranularityPayload, BiDimensionVersionEntity::setTimeGranularityPayload),
                    new MetadataBodyField<>("allowed_filter_ops_payload", BiDimensionVersionEntity::getAllowedFilterOpsPayload, BiDimensionVersionEntity::setAllowedFilterOpsPayload),
                    new MetadataBodyField<>("format_payload", BiDimensionVersionEntity::getFormatPayload, BiDimensionVersionEntity::setFormatPayload)), row -> {
                if (row.getAppId() == null || row.getDimensionId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(), "BI_DIMENSION",
                        row.getDimensionId().toString()), row.getId(), Long.toString(row.getVersionNo()), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<BiMetricVersionEntity> BI_METRIC_VERSION = NativeMetadataContentDefinition.create(
            "BI_METRIC_VERSION", "BI 指标定义", List.of(new MetadataBodyField<>("format_payload", BiMetricVersionEntity::getFormatPayload, BiMetricVersionEntity::setFormatPayload)), row -> {
                if (row.getAppId() == null || row.getMetricId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(), "BI_METRIC_VERSION",
                        row.getMetricId().toString()), row.getId(), Long.toString(row.getVersionNo()), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<BiChartVersionEntity> BI_CHART = NativeMetadataContentDefinition.create(
            "BI_CHART", "BI 图表定义", List.of(new MetadataBodyField<>("sort_payload", BiChartVersionEntity::getSortPayload, BiChartVersionEntity::setSortPayload),
                    new MetadataBodyField<>("style_payload", BiChartVersionEntity::getStylePayload, BiChartVersionEntity::setStylePayload),
                    new MetadataBodyField<>("children_payload", BiChartVersionEntity::getChildrenPayload, BiChartVersionEntity::setChildrenPayload)), row -> {
                if (row.getAppId() == null || row.getChartId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(), "BI_CHART",
                        row.getChartId().toString()), row.getId(), Long.toString(row.getVersionNo()), 1, null, null);
            });

    public static final NativeMetadataContentDefinition<BiDashboardVersionEntity> BI_DASHBOARD = NativeMetadataContentDefinition.create(
            "BI_DASHBOARD", "BI 仪表盘定义", List.of(new MetadataBodyField<>("renderer_config_payload", BiDashboardVersionEntity::getRendererConfigPayload, BiDashboardVersionEntity::setRendererConfigPayload),
                    new MetadataBodyField<>("children_payload", BiDashboardVersionEntity::getChildrenPayload, BiDashboardVersionEntity::setChildrenPayload)), row -> {
                if (row.getAppId() == null || row.getDashboardId() == null || row.getId() == null
                        || row.getVersionNo() < 0 || row.getContentDigest() == null) return null;
                return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, row.getAppId(), "BI_DASHBOARD",
                        row.getDashboardId().toString()), row.getId(), Long.toString(row.getVersionNo()), 1, null, null);
            });
}
