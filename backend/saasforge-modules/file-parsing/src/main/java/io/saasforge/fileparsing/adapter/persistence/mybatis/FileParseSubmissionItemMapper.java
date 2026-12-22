package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Set;

@Mapper
public interface FileParseSubmissionItemMapper extends BaseMapper<FileParseSubmissionItemEntity> {

    @Select("""
            <script>
            select distinct item.async_job_id from file_parse_submission_item item
            join async_job job on job.job_id = item.async_job_id
                and job.tenant_id = item.tenant_id and job.source_app_id = item.source_app_id
                and job.execution_scope = 'APP'
            where item.tenant_id = #{tenantId} and item.status = 'ACCEPTED'
                and item.async_job_id in
                <foreach collection="jobIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> findAcceptedAsyncJobIds(@Param("tenantId") Long tenantId, @Param("jobIds") Set<Long> jobIds);

    @Select("""
            <script>
            select status from file_parse_submission_item
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
                and async_job_id in
                <foreach collection="jobIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            order by id for update
            </script>
            """)
    List<String> lockAsyncJobReferenceStatuses(@Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId, @Param("jobIds") List<Long> jobIds);

    @Update("""
            <script>
            update file_parse_submission_item set async_job_id = null, version_no = version_no + 1
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
                and status != 'ACCEPTED' and async_job_id in
                <foreach collection="jobIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int detachAsyncJobs(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("jobIds") List<Long> jobIds);
}
