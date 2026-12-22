package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.application.management.ReportExecutionPage;
import io.saasforge.reporting.application.management.ReportExecutionPageQuery;
import io.saasforge.reporting.application.management.ReportExecutionRequesterOption;
import io.saasforge.reporting.application.management.ReportExportPage;
import io.saasforge.reporting.application.management.ReportExportPageQuery;
import io.saasforge.reporting.application.management.ReportSnapshotPage;
import io.saasforge.reporting.application.management.ReportSnapshotPageQuery;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ReportManagementQueryMapper {

    @Select("""
            <script>
            select e.id, e.report_definition_id as reportDefinitionId, d.code as reportCode, d.name as reportName,
                e.report_version_id as reportVersionId,
                e.async_job_id as asyncJobId, e.requested_by as requestedBy,
                u.username as requesterUsername, u.display_name as requesterDisplayName,
                e.trigger_type as triggerType, e.status, e.error_code as errorCode,
                e.error_message as errorMessage, e.created_at as submittedAt,
                e.started_at as startedAt, e.finished_at as finishedAt, s.id as snapshotId, e.version_no as versionNo
            from report_execution e join report_definition d on d.app_id = e.source_app_id and d.id = e.report_definition_id
                left join sys_user u on u.id = e.requested_by
                left join report_result_snapshot s on s.tenant_id = e.tenant_id
                and s.source_app_id = e.source_app_id and s.execution_id = e.id
            where e.tenant_id = #{tenantId}
            <if test="query.sourceAppId != null">and e.source_app_id = #{query.sourceAppId}</if>
            <if test="query.reportDefinitionId != null">and e.report_definition_id = #{query.reportDefinitionId}</if>
            <if test="query.status != null">and e.status = #{query.status}</if>
            <if test="query.triggerType != null">and e.trigger_type = #{query.triggerType}</if>
            <if test="query.requesterId != null">and e.requested_by = #{query.requesterId}</if>
            <if test="query.traceId != null">and exists(select 1 from async_job j where j.tenant_id = e.tenant_id and j.source_app_id = e.source_app_id and j.job_id = e.async_job_id and j.trace_id = #{query.traceId})</if>
            <if test="query.createdFrom != null">and e.created_at &gt;= #{query.createdFrom}</if>
            <if test="query.createdTo != null">and e.created_at &lt;= #{query.createdTo}</if>
            order by e.created_at desc, e.id desc limit #{query.limit} offset #{query.offset}
            </script>
            """)
    List<ReportExecutionPage.Item> pageExecutions(@Param("tenantId") Long tenantId, @Param("query") ReportExecutionPageQuery query);

    @Select("""
            <script>
            select e.requested_by as requesterId, max(u.username) as username, max(u.display_name) as displayName
            from report_execution e left join sys_user u on u.id = e.requested_by
            where e.tenant_id = #{tenantId}
            <if test="sourceAppId != null">and e.source_app_id = #{sourceAppId}</if>
            <if test="keyword != null">
            and (
                cast(e.requested_by as text) like concat('%', #{keyword}, '%')
                or lower(coalesce(u.username, '')) like concat('%', lower(#{keyword}), '%')
                or lower(coalesce(u.display_name, '')) like concat('%', lower(#{keyword}), '%')
            )
            </if>
            group by e.requested_by
            order by coalesce(max(u.display_name), max(u.username), cast(e.requested_by as text)), e.requested_by
            limit #{limit}
            </script>
            """)
    List<ReportExecutionRequesterOption> listExecutionRequesters(@Param("tenantId") Long tenantId,
                                                                  @Param("sourceAppId") Long sourceAppId,
                                                                  @Param("keyword") String keyword,
                                                                  @Param("limit") int limit);

    @Select("""
            <script>select count(*) from report_execution e where e.tenant_id = #{tenantId}
            <if test="query.sourceAppId != null">and e.source_app_id = #{query.sourceAppId}</if>
            <if test="query.reportDefinitionId != null">and e.report_definition_id = #{query.reportDefinitionId}</if>
            <if test="query.status != null">and e.status = #{query.status}</if>
            <if test="query.triggerType != null">and e.trigger_type = #{query.triggerType}</if>
            <if test="query.requesterId != null">and e.requested_by = #{query.requesterId}</if>
            <if test="query.traceId != null">and exists(select 1 from async_job j where j.tenant_id = e.tenant_id and j.source_app_id = e.source_app_id and j.job_id = e.async_job_id and j.trace_id = #{query.traceId})</if>
            <if test="query.createdFrom != null">and e.created_at &gt;= #{query.createdFrom}</if>
            <if test="query.createdTo != null">and e.created_at &lt;= #{query.createdTo}</if>
            </script>
            """)
    long countExecutions(@Param("tenantId") Long tenantId, @Param("query") ReportExecutionPageQuery query);

    @Select("""
            <script>
            select s.id, s.execution_id as executionId, s.report_definition_id as reportDefinitionId,
                d.code as reportCode, d.name as reportName,
                s.report_version_id as reportVersionId, v.revision_no as reportRevisionNo,
                v.status as reportVersionStatus,
                exists(select 1 from resource_share_link sh
                    where sh.tenant_id = s.tenant_id
                      and sh.app_id = s.source_app_id
                      and sh.scenario = 'REPORT_SNAPSHOT_VIEW'
                      and sh.resource_type = 'REPORT_SNAPSHOT'
                      and sh.resource_code = cast(s.id as text)
                      and sh.status = 'ACTIVE') as shared,
                s.created_at as createdAt
            from report_result_snapshot s
                join report_definition d on d.app_id = s.source_app_id and d.id = s.report_definition_id
                join report_version v on v.app_id = s.source_app_id and v.id = s.report_version_id
            where s.tenant_id = #{tenantId}
            <if test="query.sourceAppId != null">and s.source_app_id = #{query.sourceAppId}</if>
            <if test="query.reportDefinitionId != null">and s.report_definition_id = #{query.reportDefinitionId}</if>
            <if test="query.reportVersionId != null">and s.report_version_id = #{query.reportVersionId}</if>
            <if test="query.createdFrom != null">and s.created_at &gt;= #{query.createdFrom}</if>
            <if test="query.createdTo != null">and s.created_at &lt;= #{query.createdTo}</if>
            <if test="query.shared != null and query.shared">
            and exists(select 1 from resource_share_link sh
                where sh.tenant_id = s.tenant_id
                  and sh.app_id = s.source_app_id
                  and sh.scenario = 'REPORT_SNAPSHOT_VIEW'
                  and sh.resource_type = 'REPORT_SNAPSHOT'
                  and sh.resource_code = cast(s.id as text)
                  and sh.status = 'ACTIVE')
            </if>
            <if test="query.shared != null and !query.shared">
            and not exists(select 1 from resource_share_link sh
                where sh.tenant_id = s.tenant_id
                  and sh.app_id = s.source_app_id
                  and sh.scenario = 'REPORT_SNAPSHOT_VIEW'
                  and sh.resource_type = 'REPORT_SNAPSHOT'
                  and sh.resource_code = cast(s.id as text)
                  and sh.status = 'ACTIVE')
            </if>
            <if test="query.exportStatus != null">and exists(select 1 from report_export x where x.tenant_id = s.tenant_id and x.source_app_id = s.source_app_id and x.snapshot_id = s.id and x.status = #{query.exportStatus})</if>
            order by s.created_at desc, s.id desc limit #{query.limit} offset #{query.offset}
            </script>
            """)
    List<ReportSnapshotPage.Item> pageSnapshots(@Param("tenantId") Long tenantId, @Param("query") ReportSnapshotPageQuery query);

    @Select("""
            <script>select count(*) from report_result_snapshot s where s.tenant_id = #{tenantId}
            <if test="query.sourceAppId != null">and s.source_app_id = #{query.sourceAppId}</if>
            <if test="query.reportDefinitionId != null">and s.report_definition_id = #{query.reportDefinitionId}</if>
            <if test="query.reportVersionId != null">and s.report_version_id = #{query.reportVersionId}</if>
            <if test="query.createdFrom != null">and s.created_at &gt;= #{query.createdFrom}</if>
            <if test="query.createdTo != null">and s.created_at &lt;= #{query.createdTo}</if>
            <if test="query.shared != null and query.shared">
            and exists(select 1 from resource_share_link sh
                where sh.tenant_id = s.tenant_id
                  and sh.app_id = s.source_app_id
                  and sh.scenario = 'REPORT_SNAPSHOT_VIEW'
                  and sh.resource_type = 'REPORT_SNAPSHOT'
                  and sh.resource_code = cast(s.id as text)
                  and sh.status = 'ACTIVE')
            </if>
            <if test="query.shared != null and !query.shared">
            and not exists(select 1 from resource_share_link sh
                where sh.tenant_id = s.tenant_id
                  and sh.app_id = s.source_app_id
                  and sh.scenario = 'REPORT_SNAPSHOT_VIEW'
                  and sh.resource_type = 'REPORT_SNAPSHOT'
                  and sh.resource_code = cast(s.id as text)
                  and sh.status = 'ACTIVE')
            </if>
            <if test="query.exportStatus != null">and exists(select 1 from report_export x where x.tenant_id = s.tenant_id and x.source_app_id = s.source_app_id and x.snapshot_id = s.id and x.status = #{query.exportStatus})</if>
            </script>
            """)
    long countSnapshots(@Param("tenantId") Long tenantId, @Param("query") ReportSnapshotPageQuery query);

    @Select("""
            <script>
            select id, snapshot_id as snapshotId, format, status, async_job_id as asyncJobId,
                created_at as createdAt, finished_at as finishedAt, version_no as versionNo
            from report_export where tenant_id = #{tenantId} and snapshot_id = #{snapshotId}
            <if test="query.sourceAppId != null">and source_app_id = #{query.sourceAppId}</if>
            <if test="query.status != null">and status = #{query.status}</if>
            order by created_at desc, id desc limit #{query.limit} offset #{query.offset}
            </script>
            """)
    List<ReportExportPage.Item> pageSnapshotExports(@Param("tenantId") Long tenantId,
                                                     @Param("snapshotId") Long snapshotId,
                                                     @Param("query") ReportExportPageQuery query);

    @Select("""
            <script>select count(*) from report_export where tenant_id = #{tenantId} and snapshot_id = #{snapshotId}
            <if test="query.sourceAppId != null">and source_app_id = #{query.sourceAppId}</if>
            <if test="query.status != null">and status = #{query.status}</if>
            </script>
            """)
    long countSnapshotExports(@Param("tenantId") Long tenantId, @Param("snapshotId") Long snapshotId,
                              @Param("query") ReportExportPageQuery query);
}
