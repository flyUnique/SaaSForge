package io.saasforge.bi.adapter.persistence.mybatis.semantic;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

public interface BiMetricMapper extends BiLiveMapper<BiMetricEntity> {

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_metric
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiMetricEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiMetricEntity> query);
}
