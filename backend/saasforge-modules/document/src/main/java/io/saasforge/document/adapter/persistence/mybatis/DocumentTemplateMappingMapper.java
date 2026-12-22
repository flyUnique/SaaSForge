package io.saasforge.document.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DocumentTemplateMappingMapper extends BaseMapper<DocumentTemplateMappingEntity> {

    @Update("""
            update document_template_mapping set
                mapping_code = #{entity.mappingCode},
                mapping_name = #{entity.mappingName},
                status = #{entity.status},
                mapping_definition = #{entity.mappingDefinition,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                definition_checksum = #{entity.definitionChecksum},
                updated_by_type = #{entity.updatedByType},
                updated_by_id = #{entity.updatedById},
                updated_execution_reference = #{entity.updatedExecutionReference},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where app_id = #{entity.appId}
              and template_id = #{entity.templateId}
              and id = #{entity.id}
              and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") DocumentTemplateMappingEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
