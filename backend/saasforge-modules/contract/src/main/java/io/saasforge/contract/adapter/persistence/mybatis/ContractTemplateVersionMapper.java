package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractTemplateVersionMapper extends BaseMapper<ContractTemplateVersionEntity> {
    @Select("select " + ContractTemplateContent.DESCRIPTOR_COLUMNS + " from contract_template_version where app_id=#{appId} and id=#{versionId}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ContractTemplateVersionEntity selectDescriptorById(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("select " + ContractTemplateContent.DESCRIPTOR_COLUMNS + " from contract_template_version where app_id=#{appId} and template_id=#{templateId} and status='PUBLISHED' order by version_no desc limit 1")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ContractTemplateVersionEntity selectPublishedDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Select("select " + ContractTemplateContent.DESCRIPTOR_COLUMNS + " from contract_template_version where app_id=#{appId} and template_id=#{templateId} order by version_no desc,id desc offset #{offset} limit #{limit}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<ContractTemplateVersionEntity> selectPageDescriptors(@Param("appId") Long appId, @Param("templateId") Long templateId,
            @Param("offset") long offset, @Param("limit") int limit);

    @Select("""
            <script>
            select * from contract_template_version where
            <foreach collection="references" item="ref" separator=" or ">
                (app_id=#{ref.identity.appId} and template_id=cast(#{ref.identity.resourceKey} as bigint)
                 and id=#{ref.versionId} and row_version_no=cast(#{ref.contentRevision} as bigint))
            </foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<ContractTemplateVersionEntity> selectExactContent(@Param("references") List<io.saasforge.metadatachange.core.MetadataContentReference> references);


    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select * from contract_template_version where app_id = #{appId} and id = #{versionId}")
    ContractTemplateVersionEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("versionId") Long versionId
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select * from contract_template_version
            where app_id = #{appId} and template_id = #{templateId} and status = 'PUBLISHED'
            order by version_no desc limit 1
            """)
    ContractTemplateVersionEntity selectCurrentPublished(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select * from contract_template_version
            where app_id = #{appId} and template_id = #{templateId}
            order by version_no desc, id desc
            offset #{offset} limit #{limit}
            """)
    List<ContractTemplateVersionEntity> selectPage(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select count(*) from contract_template_version
            where app_id = #{appId} and template_id = #{templateId}
            """)
    long countByTemplate(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Select("""
            select coalesce(max(version_no), 0) from (
                select version_no from contract_template_version where app_id = #{appId} and template_id = #{templateId}
                union all select business_version from contract_template_installation_candidate where app_id = #{appId} and template_id = #{templateId}
            ) versions
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int selectLatestVersionNo(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Update("""
            update contract_template_version set
                version_name = #{entity.versionName}, status = #{entity.status},
                document_template_id = #{entity.documentTemplateId}, document_revision_id = #{entity.documentRevisionId}, document_mapping_id = #{entity.documentMappingId},
                variable_schema = #{entity.variableSchema,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                signer_schema = #{entity.signerSchema,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                sign_field_schema = #{entity.signFieldSchema,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                sample_data = #{entity.sampleData,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                validation_status = #{entity.validationStatus},
                validation_errors = #{entity.validationErrors,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                change_summary = #{entity.changeSummary}, updated_by = #{entity.updatedBy},
                submitted_by = #{entity.submittedBy}, published_by = #{entity.publishedBy}, retired_by = #{entity.retiredBy},
                updated_at = #{entity.updatedAt}, submitted_at = #{entity.submittedAt},
                published_at = #{entity.publishedAt}, retired_at = #{entity.retiredAt},
                preview_input_hash = #{entity.previewInputHash},
                preview_pdf_checksum = #{entity.previewPdfChecksum},
                preview_page_count = #{entity.previewPageCount}, previewed_at = #{entity.previewedAt},
                row_version_no = #{entity.rowVersionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and row_version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractTemplateVersionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Delete("""
            delete from contract_template_version
            where app_id = #{appId}
              and id = #{versionId}
              and row_version_no = #{expectedRowVersionNo}
              and status = 'DRAFT'
            """)
    int deleteDraftByAppIdAndVersion(
            @Param("appId") Long appId,
            @Param("versionId") Long versionId,
            @Param("expectedRowVersionNo") long expectedRowVersionNo
    );

    @Delete("""
            delete from contract_template_version
            where app_id = #{appId} and template_id = #{templateId}
            """)
    int deleteByTemplate(@Param("appId") Long appId, @Param("templateId") Long templateId);
}
