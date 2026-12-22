package io.saasforge.bi.application.release;

import tools.jackson.databind.json.JsonMapper;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiPortableContentTest {
    private final JsonMapper json=JsonMapper.builder().findAndAddModules().build();
    private final BiPortableContent.Parent parent=new BiPortableContent.Parent("ORDER_DATE","订单日期","包含时间语义",false);
    private final BiPortableContent.Reference dataset=new BiPortableContent.Reference("BI_DATASET_VERSION","DATA",3);
    @Test void freezesCompleteDimensionTimeSemanticsAndParentPresentationWithoutEnvironmentIds() throws Exception {
        var content=new BiPortableContent.Dimension(parent,4,dataset,"ordered_at",DimensionValueType.DATETIME,
                DimensionSemanticType.TIME,List.of(TimeGranularity.MONTH,TimeGranularity.YEAR),"Asia/Shanghai",TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.BETWEEN,DimensionFilterOperator.IS_NULL),"未提供","yyyy-MM","DESC");
        String encoded=json.writeValueAsString(content);
        assertThat(encoded).contains("订单日期","Asia/Shanghai","ISO_V1","yyyy-MM","DESC","BETWEEN","\"enabled\":false")
                .doesNotContain("appId","datasetId","versionId","createdBy","updatedBy");
        assertThat(json.readValue(encoded,BiPortableContent.Dimension.class)).isEqualTo(content);
        assertThatThrownBy(()->new BiPortableContent.Dimension(parent,4,new BiPortableContent.Reference("BI_METRIC_VERSION","DATA.TOTAL",3),
                "ordered_at",DimensionValueType.DATETIME,DimensionSemanticType.TIME,List.of(TimeGranularity.MONTH),"Asia/Shanghai",TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ),null,null,null)).hasMessageContaining("DEPENDENCY_TYPE");
    }
    @Test void freezesChartBindingRolesSortAndEveryStyleField() throws Exception {
        var dimension=new BiPortableContent.Reference("BI_DIMENSION","DATA.ORDER_DATE",4);
        var metric=new BiPortableContent.Reference("BI_METRIC_VERSION","DATA.TOTAL",5);
        var style=new BiChartStyle(true, false, true, List.of("#336699"), 2, "metric-card-grid",
                "图表描述", "数据来源", "label", "amount", 3, "HKD",
                java.util.Map.of("total", "HKD"), java.util.Map.of("total", "指标提示"),
                java.util.Map.of("category", "分类提示"));
        var chart=new BiPortableContent.Chart(new BiPortableContent.Parent("TREND","趋势图","排序与角色",true),6,dataset,BiChartType.LINE,
                List.of(new BiPortableContent.DimensionBinding(dimension,BiChartDimensionRole.CATEGORY,0,TimeGranularity.MONTH)),
                List.of(new BiPortableContent.MetricBinding(metric,BiChartMetricRole.VALUE,0)),
                new BiChartSort(BiChartSortTarget.METRIC,0,BiSortDirection.DESC,BiNullOrder.LAST),25,style);
        assertThat(json.readValue(json.writeValueAsString(chart),BiPortableContent.Chart.class)).isEqualTo(chart);
        assertThat(chart.dimensionBindings().getFirst().dimension()).isEqualTo(dimension);
    }
    @Test void freezesDashboardNavigationCustomRendererWidgetsAndFilterBindings() throws Exception {
        var chart=new BiPortableContent.Reference("BI_CHART","TREND",6);
        var dimension=new BiPortableContent.Reference("BI_DIMENSION","DATA.ORDER_DATE",4);
        var widget=new BiPortableContent.Widget("trend",chart,0,0,12,4,6,2,"完整标题",true,120);
        var content=new BiPortableContent.Dashboard(new BiPortableContent.Parent("OVERVIEW","概览","导航描述",true),7,true,12,
                "完整标题","副标题","版本描述","bi:dashboard:view",new BiDashboardRendererSpec(BiDashboardRendererType.CUSTOM,"CUSTOM_RENDERER","{\"limit\":10}"),
                12,32,8,List.of(widget),List.of(new BiPortableContent.Filter("period","期间",DimensionValueType.DATE,DimensionFilterOperator.EQ,true,null)),List.of(new BiPortableContent.FilterBinding("period","trend",chart,dimension,null)));
        assertThat(json.readValue(json.writeValueAsString(content),BiPortableContent.Dashboard.class)).isEqualTo(content);
        assertThat(content.rendererSpec().rendererKey()).isEqualTo("CUSTOM_RENDERER");
        assertThat(content.isDefault()).isTrue();assertThat(content.displayOrder()).isEqualTo(12);
    }
    @Test void preservesEveryFilterDefaultScalarWithoutLossOfTypePrecisionOrTime() throws Exception {
        var values=List.of(
                new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.INTEGER,Long.MAX_VALUE),
                new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.DECIMAL,new java.math.BigDecimal("1234567890123456789.123456789")),
                new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.DATE,java.time.LocalDate.parse("2026-10-03")),
                new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.INSTANT,java.time.Instant.parse("2026-10-03T01:02:03.123456Z")));
        for (var value:values) {
            var scalar=BiPortableContent.Scalar.fromNative(value);
            assertThat(json.readValue(json.writeValueAsString(scalar),BiPortableContent.Scalar.class).toNative()).isEqualTo(value);
        }
    }

    @Test void datasetParameterBindingsPreserveScalarTypesAndExactValuesAcrossThePortableCodec() throws Exception {
        var bindings = List.of(
                io.saasforge.bi.domain.dataset.DatasetParameterBinding.fixed("amount", true,
                        new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.DECIMAL,
                                new java.math.BigDecimal("1234567890123456789.123456789"))),
                io.saasforge.bi.domain.dataset.DatasetParameterBinding.fixed("id", true,
                        new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.INTEGER, Long.MAX_VALUE)),
                io.saasforge.bi.domain.dataset.DatasetParameterBinding.viewerFilter("date", "business_date", false,
                        new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.DATE,
                                java.time.LocalDate.parse("2026-10-03"))),
                io.saasforge.bi.domain.dataset.DatasetParameterBinding.viewerFilter("instant", "business_instant", false,
                        new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.INSTANT,
                                java.time.Instant.parse("2026-10-03T01:02:03.123456789Z"))));
        for (var binding : bindings) {
            var portable = BiPortableContent.ParameterBinding.fromNative(binding);
            var encoded = json.writeValueAsString(portable);
            assertThat(json.readValue(encoded, BiPortableContent.ParameterBinding.class).toNative()).isEqualTo(binding);
            assertThat(encoded).doesNotContain("appId", "versionId");
        }
    }

}
