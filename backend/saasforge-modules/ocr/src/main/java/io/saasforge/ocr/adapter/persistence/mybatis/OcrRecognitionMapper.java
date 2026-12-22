package io.saasforge.ocr.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Set;

@Mapper
public interface OcrRecognitionMapper extends BaseMapper<OcrRecognitionEntity> {

    @Select("""
            select 1 from pg_advisory_xact_lock(hashtextextended(cast(jsonb_build_array(
                'OCR_SUBMISSION', cast(#{tenantId} as bigint), cast(#{sourceAppId} as bigint),
                cast(#{idempotencyKey} as text)) as text), 0))
            """)
    int lockSubmission(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("idempotencyKey") String idempotencyKey);


    @Select("""
            <script>
            SELECT async_job_id
            FROM ocr_recognition
            WHERE tenant_id = #{tenantId}
              AND async_job_id IN
              <foreach collection="asyncJobIds" item="asyncJobId" open="(" separator="," close=")">
                  #{asyncJobId}
              </foreach>
            ORDER BY async_job_id
            </script>
            """)
    List<Long> findReferencedAsyncJobIds(
            @Param("tenantId") Long tenantId,
            @Param("asyncJobIds") Set<Long> asyncJobIds
    );
}
