package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FileParseRequestMapper extends BaseMapper<FileParseRequestEntity> {

    @Update("""
            UPDATE file_parse_request
            SET detail_status_revealed = true
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND id IN (
                  SELECT id
                  FROM file_parse_request
                  WHERE tenant_id = #{tenantId}
                    AND source_app_id = #{sourceAppId}
                    AND id = #{requestId}
                  FOR UPDATE SKIP LOCKED
              )
            """)
    int markDetailStatusRevealedIfUnlocked(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId
    );

}
