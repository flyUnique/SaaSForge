package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.core.delivery.FileParseTerminalJobReference;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface FileParseTerminalJobRecoveryMapper {
    @Select("""
            SELECT r.tenant_id, r.source_app_id, r.id AS request_id, r.async_job_id AS job_id,
                   r.version_no AS request_version
            FROM file_parse_request r
            JOIN async_job j ON j.job_id = r.async_job_id AND j.tenant_id = r.tenant_id
                AND j.source_app_id = r.source_app_id AND j.biz_type = r.biz_type AND j.biz_id = r.biz_id
            WHERE r.id > #{afterRequestId}
              AND r.status IN ('CREATED', 'PROCESSING', 'WAITING_CALLBACK', 'WAITING_CONFIRMATION')
              AND j.execution_scope = 'APP' AND j.job_type = 'file-parsing.pipeline'
              AND j.status IN ('FAILED', 'TIMEOUT')
            ORDER BY r.id LIMIT #{limit}
            """)
    List<FileParseTerminalJobReference> findPending(@Param("afterRequestId") Long afterRequestId, @Param("limit") int limit);
}
