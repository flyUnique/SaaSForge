package io.saasforge.bi.adapter.persistence.mybatis.chart;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

public interface BiChartDimensionBindingMapper extends BiLiveMapper<BiChartDimensionBindingEntity> {

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_chart_dimension_binding
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiChartDimensionBindingEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiChartDimensionBindingEntity> query);
}
