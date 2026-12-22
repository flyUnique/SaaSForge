package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface EsignProviderSealBindingMapper extends BaseMapper<EsignProviderSealBindingEntity> {

    @Select("select * from esign_provider_seal_binding where app_id = #{appId} and id = #{bindingId}")
    EsignProviderSealBindingEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("bindingId") Long bindingId
    );

    @Select("""
            select * from esign_provider_seal_binding
            where app_id = #{appId} and provider = #{provider} and seal_profile_id = #{sealProfileId}
              and status = 'ACTIVE'
            """)
    EsignProviderSealBindingEntity selectActive(
            @Param("appId") Long appId,
            @Param("provider") String provider,
            @Param("sealProfileId") Long sealProfileId
    );

    @Select("""
            select * from esign_provider_seal_binding
            where app_id = #{appId} and provider = #{provider}
            order by seal_profile_id, id
            """)
    List<EsignProviderSealBindingEntity> selectAll(
            @Param("appId") Long appId,
            @Param("provider") String provider
    );

    @Update("""
            update esign_provider_seal_binding set
                provider_seal_id = #{entity.providerSealId}, status = #{entity.status},
                updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") EsignProviderSealBindingEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
