package io.saasforge.document.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DocumentTemplateMapper extends BaseMapper<DocumentTemplateEntity> {

    @Update("""
            update document_template set
                template_code = #{entity.templateCode},
                template_version = #{entity.templateVersion},
                template_name = #{entity.templateName},
                template_type = #{entity.templateType},
                source_type = #{entity.sourceType},
                file_tenant_id = #{entity.fileTenantId},
                file_code = #{entity.fileCode},
                local_path = #{entity.localPath},
                content_type = #{entity.contentType},
                checksum_sha256 = #{entity.checksumSha256},
                status = #{entity.status},
                config_payload = #{entity.configPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                updated_by_type = #{entity.updatedByType},
                updated_by_id = #{entity.updatedById},
                updated_execution_reference = #{entity.updatedExecutionReference},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where app_id = #{entity.appId}
              and id = #{entity.id}
              and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") DocumentTemplateEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
