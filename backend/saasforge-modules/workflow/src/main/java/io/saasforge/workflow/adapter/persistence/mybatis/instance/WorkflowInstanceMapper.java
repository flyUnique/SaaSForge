package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface WorkflowInstanceMapper extends BaseMapper<WorkflowInstanceEntity> {

    @Update("""
            <script>
            update workflow_instance
            set status = #{entity.status},
                completed_at = #{entity.completedAt},
                cancelled_at = #{entity.cancelledAt},
                <if test="entity.updatedAt != null">updated_at = #{entity.updatedAt},</if>
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and source_app_id = #{entity.sourceAppId}
              and tenant_id = #{entity.tenantId}
              and flow_code = #{entity.flowCode}
              and flow_version = #{entity.flowVersion}
              and flow_mode = #{entity.flowMode}
              <choose>
                <when test="entity.templateId == null">and template_id is null</when>
                <otherwise>and template_id = #{entity.templateId}</otherwise>
              </choose>
              <choose>
                <when test="entity.expectedContentHash == null">and expected_content_hash is null</when>
                <otherwise>and expected_content_hash = #{entity.expectedContentHash}</otherwise>
              </choose>
            </script>
            """)
    int updateState(@Param("entity") WorkflowInstanceEntity entity);

    @Select("""
            select exists (select 1 from workflow_instance
            where source_app_id = #{sourceAppId}
              and flow_code = #{flowCode}
              and flow_version = #{flowVersion}
              and status = 'ACTIVE')
            """)
    boolean existsActiveByAppTemplate(
            @Param("sourceAppId") Long sourceAppId,
            @Param("flowCode") String flowCode,
            @Param("flowVersion") int flowVersion
    );

    @Select("""
            select *
            from workflow_instance
            where tenant_id = #{tenantId}
              and id = #{instanceId}
            for update
            """)
    WorkflowInstanceEntity selectByTenantAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );

    @Select("""
            select *
            from workflow_instance
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and id = #{instanceId}
            for update
            """)
    WorkflowInstanceEntity selectBySourceAppTenantAndIdForUpdate(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );

    @Select("""
            select count(1)
            from workflow_instance
            where source_app_id = #{sourceAppId}
              and tenant_id = #{tenantId}
              and flow_code = #{flowCode}
              and flow_version = #{flowVersion}
              and status = 'ACTIVE'
            """)
    int countActiveByTemplate(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode,
            @Param("flowVersion") int flowVersion
    );
}
