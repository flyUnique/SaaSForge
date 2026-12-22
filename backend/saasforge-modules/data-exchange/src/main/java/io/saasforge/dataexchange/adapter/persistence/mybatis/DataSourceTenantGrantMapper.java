package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.ResultMap;

public interface DataSourceTenantGrantMapper extends BaseMapper<DataSourceTenantGrantEntity> {

    @Select("""
            select exists (
                select 1
                from exchange_data_source_tenant_grant g
                join exchange_data_source d
                  on d.id = g.data_source_id
                 and d.app_id = #{appId}
                where g.data_source_id = #{dataSourceId}
                  and g.tenant_id = #{tenantId}
            )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    boolean existsActiveGrant(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("tenantId") Long tenantId
    );

    @Select("""
            select g.*
            from exchange_data_source_tenant_grant g
            join exchange_data_source d
              on d.id = g.data_source_id
             and d.app_id = #{appId}
            where g.data_source_id = #{dataSourceId}
              and g.tenant_id = #{tenantId}
            """)
    @ResultMap("mybatis-plus_DataSourceTenantGrantEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceTenantGrantEntity selectActiveGrant(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("tenantId") Long tenantId
    );

    @Select("""
            select g.id
            from exchange_data_source_tenant_grant g
            join exchange_data_source s on s.id=g.data_source_id and s.app_id=#{appId}
            where g.id=#{grantId} and g.data_source_id=#{dataSourceId} and g.tenant_id=#{tenantId}
              and s.metadata_scope='APP'
            for update of g
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long lockExecutionGrant(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("dataSourceId") Long dataSourceId, @Param("grantId") Long grantId);

    @Delete("""
            delete from exchange_data_source_tenant_grant g
            using exchange_data_source d
            where d.id = g.data_source_id
              and d.app_id = #{appId}
              and g.data_source_id = #{dataSourceId}
              and g.tenant_id = #{tenantId}
            """)
    int deleteGrant(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("tenantId") Long tenantId
    );
}
