package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

public interface BiDashboardWidgetMapper extends BiLiveMapper<BiDashboardWidgetEntity> {

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_dashboard_widget
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardWidgetEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiDashboardWidgetEntity> query);
}
