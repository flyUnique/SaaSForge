package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.application.operations.ReportOperationsOverview;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.application.operations.ReportOperationsTrends;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ReportOperationsQueryMapper {

    @Select("""
            select count(*) from report_execution
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and status in ('QUEUED', 'RUNNING')
            """)
    long countActiveExecutions(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId);

    @Select("""
            select count(*) from report_export
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and status in ('QUEUED', 'RUNNING')
            """)
    long countActiveExports(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId);

    @Select("""
            select count(*) from report_execution
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId}
                and status = 'FAILED' and created_at >= #{since}
            """)
    long countRecentFailedExecutions(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                     @Param("since") Instant since);

    @Select("""
            select payload_storage_type as storageType,
                count(*) as snapshotCount,
                coalesce(sum(coalesce((manifest_json ->> 'encodedPayloadBytes')::bigint, 0)), 0) as payloadBytes,
                coalesce(max(coalesce((manifest_json ->> 'encodedPayloadBytes')::bigint, 0)), 0) as maxPayloadBytes
            from report_result_snapshot
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId}
            group by payload_storage_type
            order by payload_storage_type
            """)
    List<ReportOperationsOverview.Storage> storageSummary(@Param("sourceAppId") Long sourceAppId,
                                                          @Param("tenantId") Long tenantId);

    @Select("""
            select e.id as executionId, e.report_definition_id as reportDefinitionId,
                d.code as reportCode, d.name as reportName,
                e.report_version_id as reportVersionId, v.revision_no as reportRevisionNo,
                v.status as reportVersionStatus, e.error_code as errorCode,
                e.created_at as submittedAt, e.finished_at as finishedAt
            from report_execution e
                join report_definition d on d.app_id = e.source_app_id and d.id = e.report_definition_id
                join report_version v on v.app_id = e.source_app_id and v.id = e.report_version_id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId} and e.status = 'FAILED'
            order by coalesce(e.finished_at, e.updated_at, e.created_at) desc, e.id desc
            limit #{limit}
            """)
    List<ReportOperationsOverview.Failure> recentFailures(@Param("sourceAppId") Long sourceAppId,
                                                          @Param("tenantId") Long tenantId,
                                                          @Param("limit") int limit);

    @Select("""
            select bucket_start as bucketStart,
                sum(executions) as executions,
                sum(failed_executions) as failedExecutions,
                sum(exports) as exports,
                sum(snapshots) as snapshots,
                sum(snapshot_bytes) as snapshotBytes
            from (
                select date_trunc('hour', created_at) as bucket_start,
                    count(*) as executions,
                    count(*) filter (where status = 'FAILED') as failed_executions,
                    0::bigint as exports,
                    0::bigint as snapshots,
                    0::bigint as snapshot_bytes
                from report_execution
                where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at >= #{since}
                group by date_trunc('hour', created_at)
                union all
                select date_trunc('hour', created_at) as bucket_start,
                    0::bigint as executions,
                    0::bigint as failed_executions,
                    count(*) as exports,
                    0::bigint as snapshots,
                    0::bigint as snapshot_bytes
                from report_export
                where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at >= #{since}
                group by date_trunc('hour', created_at)
                union all
                select date_trunc('hour', created_at) as bucket_start,
                    0::bigint as executions,
                    0::bigint as failed_executions,
                    0::bigint as exports,
                    count(*) as snapshots,
                    coalesce(sum(coalesce((manifest_json ->> 'encodedPayloadBytes')::bigint, 0)), 0) as snapshot_bytes
                from report_result_snapshot
                where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at >= #{since}
                group by date_trunc('hour', created_at)
            ) trend
            group by bucket_start
            order by bucket_start
            """)
    List<ReportOperationsTrends.Bucket> trends(@Param("sourceAppId") Long sourceAppId,
                                               @Param("tenantId") Long tenantId,
                                               @Param("since") Instant since);

    @Select("""
            <script>
            select count(*) filter (
                       where execution.status in ('SUCCEEDED', 'FAILED', 'CANCELLED')) as sampleCount,
                   count(*) filter (
                       where execution.status in ('FAILED', 'CANCELLED')) as failureCount
            from metadata_version_route_binding binding
            join report_execution execution on execution.route_binding_id=binding.id
                and execution.source_app_id=binding.source_app_id and execution.tenant_id=binding.tenant_id
            where binding.source_app_id=#{sourceAppId} and binding.resource_type='REPORT_VERSION'
                and binding.resource_key=#{resourceKey} and (binding.decision_json->>'policyRevision')::bigint=#{policyRevision}
                and binding.decision_json->'version'->'reference'->>'version' in
                <foreach collection="candidateVersions" item="version" open="(" separator="," close=")">#{version}</foreach>
                and execution.created_at&gt;=#{fromInclusive} and execution.created_at&lt;#{toExclusive}
            </script>
            """)
    ReportOperationsQueryService.ReleaseObservation releaseObservation(
            @Param("sourceAppId") Long sourceAppId,
            @Param("resourceKey") String resourceKey,
            @Param("candidateVersions") java.util.List<String> candidateVersions,
            @Param("policyRevision") long policyRevision,
            @Param("fromInclusive") Instant fromInclusive,
            @Param("toExclusive") Instant toExclusive
    );

    @Select("""
            select referenceType, referenceCount
            from (
                select 'FIXED_SCHEDULE' as referenceType, count(*) as referenceCount, 1 as priority
                from report_schedule
                where source_app_id = #{sourceAppId} and report_version_id = #{reportVersionId}
                union all
                select 'ROUTE_BINDING', count(*), 2
                from metadata_version_route_binding
                where source_app_id=#{sourceAppId} and resource_type='REPORT_VERSION'
                    and decision_json->'version'->'reference'->>'version'=#{reportVersionId}::text
                union all
                select 'ROUTE_POLICY',count(*),2 from metadata_version_route_revision revision
                join metadata_version_route_policy policy on policy.id=revision.policy_id
                where policy.metadata_scope='APP' and policy.app_id=#{sourceAppId} and policy.resource_type='REPORT_VERSION'
                    and exists(select 1 from jsonb_array_elements(revision.versions_json) v where v->'reference'->>'version'=#{reportVersionId}::text)
                union all
                select 'REPORT_EXECUTION', count(*), 3
                from report_execution
                where source_app_id = #{sourceAppId} and report_version_id = #{reportVersionId}
                union all
                select 'REPORT_SNAPSHOT', count(*), 4
                from report_result_snapshot
                where source_app_id = #{sourceAppId} and report_version_id = #{reportVersionId}
            ) refs
            where referenceCount > 0
            order by priority
            limit 1
            """)
    ReportOperationsQueryService.VersionReference versionReference(
            @Param("sourceAppId") Long sourceAppId,
            @Param("reportVersionId") Long reportVersionId
    );
}
