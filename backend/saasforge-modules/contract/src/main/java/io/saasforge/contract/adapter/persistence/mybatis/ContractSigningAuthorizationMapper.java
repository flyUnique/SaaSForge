package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractSigningAuthorizationMapper extends BaseMapper<ContractSigningAuthorizationEntity> {

    @Select("select * from contract_signing_entity_signer where app_id = #{appId} and id = #{authorizationId}")
    ContractSigningAuthorizationEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("authorizationId") Long authorizationId
    );

    @Select("""
            select * from contract_signing_entity_signer
            where app_id = #{appId}
              and signing_entity_id = #{signingEntityId}
              and signer_profile_id = #{signerProfileId}
            order by created_at, id
            """)
    List<ContractSigningAuthorizationEntity> selectByEntityAndSigner(
            @Param("appId") Long appId,
            @Param("signingEntityId") Long signingEntityId,
            @Param("signerProfileId") Long signerProfileId
    );

    @Select("""
            <script>
            select * from contract_signing_entity_signer
            where app_id = #{appId}
            <if test="includeDisabled == false">and authorization_status = 'ACTIVE'</if>
            order by signing_entity_id, signer_profile_id, capacity, id
            </script>
            """)
    List<ContractSigningAuthorizationEntity> selectAllByAppId(
            @Param("appId") Long appId,
            @Param("includeDisabled") boolean includeDisabled
    );

    @Update("""
            update contract_signing_entity_signer set
                capacity = #{entity.capacity}, authorization_status = #{entity.authorizationStatus},
                effective_from = #{entity.effectiveFrom}, effective_to = #{entity.effectiveTo},
                updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractSigningAuthorizationEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
