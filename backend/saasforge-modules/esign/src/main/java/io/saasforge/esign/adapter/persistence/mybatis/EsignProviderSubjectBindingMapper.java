package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface EsignProviderSubjectBindingMapper extends BaseMapper<EsignProviderSubjectBindingEntity> {

    @Select("select * from esign_provider_subject_binding where app_id = #{appId} and id = #{bindingId}")
    EsignProviderSubjectBindingEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("bindingId") Long bindingId
    );

    @Select("""
            select * from esign_provider_subject_binding
            where app_id = #{appId} and provider = #{provider} and subject_type = #{subjectType}
              and subject_id = #{subjectId} and status = 'ACTIVE'
            """)
    EsignProviderSubjectBindingEntity selectActive(
            @Param("appId") Long appId,
            @Param("provider") String provider,
            @Param("subjectType") String subjectType,
            @Param("subjectId") String subjectId
    );

    @Select("""
            select * from esign_provider_subject_binding
            where app_id = #{appId} and provider = #{provider}
            order by subject_type, subject_id, id
            """)
    List<EsignProviderSubjectBindingEntity> selectAll(
            @Param("appId") Long appId,
            @Param("provider") String provider
    );

    @Update("""
            update esign_provider_subject_binding set
                provider_account_id = #{entity.providerAccountId},
                provider_organization_id = #{entity.providerOrganizationId},
                status = #{entity.status}, updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") EsignProviderSubjectBindingEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
