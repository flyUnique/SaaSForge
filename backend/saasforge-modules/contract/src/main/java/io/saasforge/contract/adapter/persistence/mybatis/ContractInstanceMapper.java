package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

@Mapper
public interface ContractInstanceMapper extends BaseMapper<ContractInstanceEntity> {

    @Select("select * from contract_instance where tenant_id = #{tenantId} and id = #{instanceId}")
    ContractInstanceEntity selectByTenantIdAndId(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );

    @Select("""
            select * from contract_instance
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and id = #{instanceId}
            for update
            """)
    ContractInstanceEntity selectByScopeAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("instanceId") Long instanceId
    );

    @Select("select * from contract_instance where tenant_id = #{tenantId} and idempotency_key = #{key}")
    ContractInstanceEntity selectByTenantIdAndIdempotencyKey(
            @Param("tenantId") Long tenantId,
            @Param("key") String key
    );

    @Select("""
            <script>
            select * from contract_instance
            where tenant_id = #{tenantId} and biz_type = #{bizType}
              and biz_id in
              <foreach collection="bizIds" item="bizId" open="(" separator="," close=")">
                #{bizId}
              </foreach>
            order by created_at desc
            </script>
            """)
    List<ContractInstanceEntity> selectByTenantIdAndBizIds(
            @Param("tenantId") Long tenantId,
            @Param("bizType") String bizType,
            @Param("bizIds") Collection<String> bizIds
    );

    @Select("""
            <script>
            select * from contract_instance
            where tenant_id = #{tenantId}
              <if test="contractNo != null and contractNo != ''">and contract_no ilike concat('%', #{contractNo}, '%')</if>
              <if test="bizType != null and bizType != ''">and biz_type = #{bizType}</if>
              <if test="bizId != null and bizId != ''">and biz_id = #{bizId}</if>
              <if test="status != null and status != ''">and status = #{status}</if>
            order by created_at desc, id desc
            offset #{offset} limit #{limit}
            </script>
            """)
    List<ContractInstanceEntity> selectPage(
            @Param("tenantId") Long tenantId,
            @Param("contractNo") String contractNo,
            @Param("bizType") String bizType,
            @Param("bizId") String bizId,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select count(*) from contract_instance
            where tenant_id = #{tenantId}
              <if test="contractNo != null and contractNo != ''">and contract_no ilike concat('%', #{contractNo}, '%')</if>
              <if test="bizType != null and bizType != ''">and biz_type = #{bizType}</if>
              <if test="bizId != null and bizId != ''">and biz_id = #{bizId}</if>
              <if test="status != null and status != ''">and status = #{status}</if>
            </script>
            """)
    long countPage(
            @Param("tenantId") Long tenantId,
            @Param("contractNo") String contractNo,
            @Param("bizType") String bizType,
            @Param("bizId") String bizId,
            @Param("status") String status
    );

    @Select("""
            select count(*) from contract_instance
            where source_app_id = #{sourceAppId}
              and (
                  template_id = #{templateId}
                  or template_version_id in (
                      select id from contract_template_version
                      where app_id = #{sourceAppId} and template_id = #{templateId}
                  )
              )
            """)
    long countBySourceAppIdAndTemplateId(
            @Param("sourceAppId") Long sourceAppId,
            @Param("templateId") Long templateId
    );

    @Insert("""
            insert into contract_instance (
                id, tenant_id, source_app_id, biz_type, biz_id, contract_no,
                template_id, template_version_id, generated_file_code, signed_file_code, status,
                idempotency_key, signing_entity_id, signer_profile_id, seal_profile_id,
                variable_snapshot, signing_entity_snapshot, signer_snapshot,
                signing_policy_snapshot, sign_field_snapshot, created_at, updated_at, version_no
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{bizType}, #{bizId}, #{contractNo},
                #{templateId}, #{templateVersionId}, #{generatedFileCode}, #{signedFileCode}, #{status},
                #{idempotencyKey}, #{signingEntityId}, #{signerProfileId}, #{sealProfileId},
                #{variableSnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{signingEntitySnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{signerSnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{signingPolicySnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{signFieldSnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{createdAt}, #{updatedAt}, #{versionNo}
            ) on conflict (tenant_id, idempotency_key) do nothing
            """)
    int insertIfAbsent(ContractInstanceEntity entity);

    @Update("""
            update contract_instance set
                generated_file_code = #{entity.generatedFileCode},
                signed_file_code = #{entity.signedFileCode},
                status = #{entity.status},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where tenant_id = #{entity.tenantId} and id = #{entity.id}
              and version_no = #{expectedVersionNo}
            """)
    int updateByTenantIdAndVersion(
            @Param("entity") ContractInstanceEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
