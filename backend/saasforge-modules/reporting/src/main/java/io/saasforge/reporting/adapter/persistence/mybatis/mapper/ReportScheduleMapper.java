package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportScheduleEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Optional;

@Mapper
public interface ReportScheduleMapper {

    @Insert("""
            insert into report_schedule (id, tenant_id, source_app_id, report_definition_id, report_code,
                report_version_id, scheduled_task_schedule_id, schedule_name, timezone, cron_expression,
                selection_mode, route_binding_id,
                parameters_json, execution_principal_id, notification_policy_json, share_policy_json, status,
                last_execution_id, last_snapshot_id, last_trigger_at, next_trigger_at, created_by, updated_by,
                created_at, updated_at, version_no)
            values (#{id}, #{tenantId}, #{sourceAppId}, #{reportDefinitionId}, #{reportCode}, #{reportVersionId},
                #{scheduledTaskScheduleId}, #{scheduleName}, #{timezone}, #{cronExpression},
                #{selectionMode}, #{routeBindingId},
                cast(#{parametersJson} as jsonb), #{executionPrincipalId}, cast(#{notificationPolicyJson} as jsonb),
                cast(#{sharePolicyJson} as jsonb), #{status}, #{lastExecutionId}, #{lastSnapshotId}, #{lastTriggerAt},
                #{nextTriggerAt}, #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt}, #{versionNo})
            """)
    int insert(ReportScheduleEntity entity);

    @Update("""
            update report_schedule
            set report_definition_id = #{entity.reportDefinitionId}, report_code = #{entity.reportCode},
                report_version_id = #{entity.reportVersionId},
                selection_mode = #{entity.selectionMode}, route_binding_id = #{entity.routeBindingId},
                scheduled_task_schedule_id = #{entity.scheduledTaskScheduleId},
                schedule_name = #{entity.scheduleName}, timezone = #{entity.timezone},
                cron_expression = #{entity.cronExpression},
                parameters_json = cast(#{entity.parametersJson} as jsonb),
                execution_principal_id = #{entity.executionPrincipalId},
                notification_policy_json = cast(#{entity.notificationPolicyJson} as jsonb),
                share_policy_json = cast(#{entity.sharePolicyJson} as jsonb), status = #{entity.status},
                last_execution_id = #{entity.lastExecutionId}, last_snapshot_id = #{entity.lastSnapshotId},
                last_trigger_at = #{entity.lastTriggerAt}, next_trigger_at = #{entity.nextTriggerAt},
                updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where tenant_id = #{entity.tenantId} and source_app_id = #{entity.sourceAppId} and id = #{entity.id}
                and version_no = #{expectedVersionNo}
            """)
    int update(@Param("entity") ReportScheduleEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Select("""
            select id, tenant_id as tenantId, source_app_id as sourceAppId, report_definition_id as reportDefinitionId,
                report_code as reportCode, report_version_id as reportVersionId,
                selection_mode as selectionMode, route_binding_id as routeBindingId,
                scheduled_task_schedule_id as scheduledTaskScheduleId, schedule_name as scheduleName, timezone,
                cron_expression as cronExpression, parameters_json::text as parametersJson,
                execution_principal_id as executionPrincipalId,
                notification_policy_json::text as notificationPolicyJson, share_policy_json::text as sharePolicyJson,
                status, last_execution_id as lastExecutionId, last_snapshot_id as lastSnapshotId,
                last_trigger_at as lastTriggerAt, next_trigger_at as nextTriggerAt, created_by as createdBy,
                updated_by as updatedBy, created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from report_schedule
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and id = #{id}
            """)
    Optional<ReportScheduleEntity> findById(@Param("tenantId") Long tenantId,
                                             @Param("sourceAppId") Long sourceAppId, @Param("id") Long id);

    @Select("""
            <script>
            select id, tenant_id as tenantId, source_app_id as sourceAppId, report_definition_id as reportDefinitionId,
                report_code as reportCode, report_version_id as reportVersionId,
                selection_mode as selectionMode, route_binding_id as routeBindingId,
                scheduled_task_schedule_id as scheduledTaskScheduleId, schedule_name as scheduleName, timezone,
                cron_expression as cronExpression, parameters_json::text as parametersJson,
                execution_principal_id as executionPrincipalId,
                notification_policy_json::text as notificationPolicyJson, share_policy_json::text as sharePolicyJson,
                status, last_execution_id as lastExecutionId, last_snapshot_id as lastSnapshotId,
                last_trigger_at as lastTriggerAt, next_trigger_at as nextTriggerAt, created_by as createdBy,
                updated_by as updatedBy, created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from report_schedule
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
                <if test="reportDefinitionId != null">
                and report_definition_id = #{reportDefinitionId}
                </if>
            order by updated_at desc
            limit #{limit} offset #{offset}
            </script>
            """)
    List<ReportScheduleEntity> page(@Param("tenantId") Long tenantId,
                                    @Param("sourceAppId") Long sourceAppId,
                                    @Param("reportDefinitionId") Long reportDefinitionId, @Param("limit") int limit,
                                    @Param("offset") long offset);

    @Select("""
            <script>
            select count(*)
            from report_schedule
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
                <if test="reportDefinitionId != null">
                and report_definition_id = #{reportDefinitionId}
                </if>
            </script>
            """)
    long count(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
               @Param("reportDefinitionId") Long reportDefinitionId);
}
