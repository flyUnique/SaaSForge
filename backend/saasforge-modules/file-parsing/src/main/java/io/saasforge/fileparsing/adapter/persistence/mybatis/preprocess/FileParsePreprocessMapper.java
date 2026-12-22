package io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import java.util.Map;

@Mapper
public interface FileParsePreprocessMapper extends BaseMapper<FileParsePreprocessUnitEntity> {
    @Select("""
        select status, version_no, requested_by_type, requested_by_id, async_job_id from file_parse_request
        where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{scope.requestId} for update
        """)
    Map<String, Object> lockRequest(@Param("scope") FileParseExecutionScope scope);
    @Select("""
        select exists(select 1 from file_parse_stage_receipt r join file_parse_request q
            on q.tenant_id=r.tenant_id and q.source_app_id=r.source_app_id and q.id=r.request_id and q.async_job_id=r.async_job_id
            where r.tenant_id=#{context.scope.tenantId} and r.source_app_id=#{context.scope.sourceAppId}
            and r.request_id=#{context.scope.requestId} and r.id=#{context.receiptId} and r.request_generation=#{context.generation}
            and r.status in ('PREPARED','WAITING_CALLBACK')
            and not exists(select 1 from file_parse_stage_receipt newer where newer.tenant_id=r.tenant_id
                and newer.source_app_id=r.source_app_id and newer.request_id=r.request_id and newer.stage_code=r.stage_code
                and newer.stage_attempt>r.stage_attempt))
        """)
    boolean receiptCurrent(@Param("context") FileParsePreprocessContext context);
    @Select("""
        select exists(select 1 from file_parse_artifact where tenant_id=#{scope.tenantId}
            and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId}
            and artifact_id=#{id} and checksum_sha256=#{digest})
        """)
    boolean artifactMatches(@Param("scope") FileParseExecutionScope scope, @Param("id") Long id, @Param("digest") String digest);
    @Select("""
        select exists(select 1 from file_parse_artifact_relation where tenant_id=#{scope.tenantId}
            and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId}
            and parent_artifact_id=#{parent} and child_artifact_id=#{child} and relation_type=#{type})
        """)
    boolean relationExists(@Param("scope") FileParseExecutionScope scope, @Param("parent") Long parent,
            @Param("child") Long child, @Param("type") String type);
    @Select("""
        select exists(select 1 from file_parse_artifact where tenant_id=#{scope.tenantId}
            and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId} and artifact_id=#{artifact.artifactId}
            and file_code=#{artifact.fileCode} and checksum_sha256=#{artifact.checksumSha256} and content_type=#{artifact.contentType}
            and size_bytes=#{artifact.sizeBytes} and width is not distinct from #{artifact.width}
            and height is not distinct from #{artifact.height} and safe_summary=cast(#{summary} as jsonb)
            and stage_receipt_id is not distinct from #{artifact.stageReceiptId} and artifact_role=#{role}
            and input_item_id is not distinct from #{artifact.inputItemId} and page_index is not distinct from #{artifact.pageIndex}
            and groupable=#{artifact.groupable} and restricted=#{artifact.restricted}
            and produced_by_type=#{artifact.producedByType} and produced_by_id is not distinct from #{artifact.producedById}
            and produced_by_ref is not distinct from #{artifact.producedByRef})
        """)
    boolean outputMatches(@Param("scope") FileParseExecutionScope scope,
            @Param("artifact") io.saasforge.fileparsing.core.workspace.FileParseArtifact artifact,
            @Param("summary") String summary, @Param("role") String role);
    @Select("""
        select exists(select 1 from file_parse_preprocess_unit_output where tenant_id=#{scope.tenantId}
            and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId} and unit_id=#{unitId}
            and artifact_id=#{artifactId} and checksum_sha256=#{digest} and execution_ref=#{executionRef}
            and role='PRIMARY' and output_order=0)
        """)
    boolean unitOutputMatches(@Param("scope") FileParseExecutionScope scope, @Param("unitId") Long unitId,
            @Param("artifactId") Long artifactId, @Param("digest") String digest, @Param("executionRef") String executionRef);
    @Select("""
        select exists(select 1 from file_parse_input_item where tenant_id=#{scope.tenantId}
            and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId} and input_item_id=#{item.inputItemId}
            and file_code=#{item.fileCode} and checksum_sha256=#{item.checksumSha256} and size_bytes=#{item.sizeBytes}
            and content_type=#{item.contentType} and item_order=#{item.itemOrder}
            and parent_input_item_id is not distinct from #{item.parentInputItemId} and source_kind='ARCHIVE_MEMBER'
            and state='INSPECTED' and safe_summary=cast(#{summary} as jsonb))
        """)
    boolean inputMatches(@Param("scope") FileParseExecutionScope scope,
            @Param("item") io.saasforge.fileparsing.core.workspace.FileParseInputItem item, @Param("summary") String summary);
    @Select("""
        select coalesce(sum(a.size_bytes),0) as total_bytes, count(*) as successes, count(a.artifact_id) as artifacts
        from file_parse_preprocess_unit u left join file_parse_artifact a on a.tenant_id=u.tenant_id
            and a.source_app_id=u.source_app_id and a.request_id=u.request_id and a.artifact_id=u.output_artifact_id
        where u.tenant_id=#{scope.tenantId} and u.source_app_id=#{scope.sourceAppId} and u.request_id=#{scope.requestId}
            and u.batch_code=#{batchCode} and u.state='SUCCEEDED'
        """)
    Map<String,Object> successfulBatchBytes(@Param("scope") FileParseExecutionScope scope, @Param("batchCode") String batchCode);
    @Insert("""
        insert into file_parse_preprocess_unit_output(id,tenant_id,source_app_id,request_id,unit_id,artifact_id,role,output_order,checksum_sha256,execution_ref,created_at)
        values(#{id},#{unit.tenantId},#{unit.sourceAppId},#{unit.requestId},#{unit.id},#{unit.outputArtifactId},'PRIMARY',0,#{checksum},#{unit.executionRef},#{unit.completedAt})
        """)
    int insertOutput(@Param("id") Long id, @Param("unit") FileParsePreprocessUnitEntity unit, @Param("checksum") String checksum);
    @Select("""
        select id as output_id,tenant_id,source_app_id,request_id,unit_id,artifact_id,role,output_order,checksum_sha256,execution_ref,created_at
        from file_parse_preprocess_unit_output where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
            and request_id=#{scope.requestId} and unit_id=#{unitId} order by output_order,id
        """)
    java.util.List<io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.Output> outputs(
            @Param("scope") FileParseExecutionScope scope, @Param("unitId") Long unitId);

}
