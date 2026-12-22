package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

public interface BiDashboardFilterBindingMapper extends BiLiveMapper<BiDashboardFilterBindingEntity> {

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_dashboard_filter_binding
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardFilterBindingEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiDashboardFilterBindingEntity> query);
}
