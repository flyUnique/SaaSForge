package io.saasforge.iam.adapter.persistence.mybatis.app;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IamTenantAppMapper extends BaseMapper<IamTenantAppEntity> {

    @Select("""
            select count(*)
            from sys_tenant_app
            where tenant_id = #{tenantId}
              and app_id = #{appId}
              and status = 'ACTIVE'
            """)
    long countActiveByTenantIdAndAppId(@Param("tenantId") Long tenantId, @Param("appId") Long appId);

    @Select("""
            <script>
            select tenant_id
            from sys_tenant_app
            where app_id = #{appId}
              and status = 'ACTIVE'
              and tenant_id in
              <foreach collection="tenantIds" item="tenantId" open="(" separator="," close=")">
                  #{tenantId}
              </foreach>
            </script>
            """)
    List<Long> selectActiveTenantIdsByAppId(
            @Param("appId") Long appId,
            @Param("tenantIds") List<Long> tenantIds
    );
}
