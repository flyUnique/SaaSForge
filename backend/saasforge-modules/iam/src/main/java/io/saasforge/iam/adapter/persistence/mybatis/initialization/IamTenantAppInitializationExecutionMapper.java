package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IamTenantAppInitializationExecutionMapper
        extends BaseMapper<IamTenantAppInitializationExecutionEntity> {

    @Update("""
            update sys_tenant_app_initialization_execution set
                status = #{entity.status},
                async_job_id = #{entity.asyncJobId},
                summary = #{entity.summary,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                error_summary = #{entity.errorSummary},
                started_at = #{entity.startedAt},
                finished_at = #{entity.finishedAt},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and tenant_id = #{entity.tenantId}
              and version_no = #{expectedVersionNo}
            """)
    int updateByTenantIdAndVersion(
            @Param("entity") IamTenantAppInitializationExecutionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
