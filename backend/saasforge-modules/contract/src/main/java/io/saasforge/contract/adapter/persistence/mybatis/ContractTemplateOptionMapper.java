package io.saasforge.contract.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ContractTemplateOptionMapper {

    @Select("""
            select id, app_id as appId, template_version_id as templateVersionId, sign_mode as signMode,
                   sign_deadline_days as signDeadlineDays, allow_runtime_selection as allowRuntimeSelection,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_signing_policy
            where app_id = #{appId} and template_version_id = #{versionId}
            """)
    ContractTemplatePolicyEntity selectPolicy(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("""
            select id, app_id as appId, template_version_id as templateVersionId,
                   signing_entity_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_entity_option
            where app_id = #{appId} and template_version_id = #{versionId}
            order by id
            """)
    List<ContractTemplateOptionEntity> selectEntityOptions(
            @Param("appId") Long appId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select id, app_id as appId, template_version_id as templateVersionId,
                   entity_signer_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_signer_option
            where app_id = #{appId} and template_version_id = #{versionId}
            order by id
            """)
    List<ContractTemplateOptionEntity> selectSignerOptions(
            @Param("appId") Long appId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select id, app_id as appId, template_version_id as templateVersionId,
                   seal_profile_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_seal_option
            where app_id = #{appId} and template_version_id = #{versionId}
            order by id
            """)
    List<ContractTemplateOptionEntity> selectSealOptions(
            @Param("appId") Long appId,
            @Param("versionId") Long versionId
    );

    @Select("""
            <script>
            select id, app_id as appId, template_version_id as templateVersionId, sign_mode as signMode,
                   sign_deadline_days as signDeadlineDays, allow_runtime_selection as allowRuntimeSelection,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_signing_policy
            where app_id = #{appId} and template_version_id in <foreach collection="versionIds" item="id" open="(" close=")" separator=",">#{id}</foreach>
            </script>
            """)
    List<ContractTemplatePolicyEntity> selectPolicyBatch(@Param("appId") Long appId, @Param("versionIds") List<Long> versionIds);

    @Select("""
            <script>
            select id, app_id as appId, template_version_id as templateVersionId,
                   signing_entity_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_entity_option
            where app_id = #{appId} and template_version_id in <foreach collection="versionIds" item="id" open="(" close=")" separator=",">#{id}</foreach>
            order by id
            </script>
            """)
    List<ContractTemplateOptionEntity> selectEntityOptionsBatch(@Param("appId") Long appId, @Param("versionIds") List<Long> versionIds);

    @Select("""
            <script>
            select id, app_id as appId, template_version_id as templateVersionId,
                   entity_signer_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_signer_option
            where app_id = #{appId} and template_version_id in <foreach collection="versionIds" item="id" open="(" close=")" separator=",">#{id}</foreach>
            order by id
            </script>
            """)
    List<ContractTemplateOptionEntity> selectSignerOptionsBatch(@Param("appId") Long appId, @Param("versionIds") List<Long> versionIds);

    @Select("""
            <script>
            select id, app_id as appId, template_version_id as templateVersionId,
                   seal_profile_id as referenceId, is_default as defaultOption,
                   created_at as createdAt, updated_at as updatedAt, version_no as versionNo
            from contract_template_seal_option
            where app_id = #{appId} and template_version_id in <foreach collection="versionIds" item="id" open="(" close=")" separator=",">#{id}</foreach>
            order by id
            </script>
            """)
    List<ContractTemplateOptionEntity> selectSealOptionsBatch(@Param("appId") Long appId, @Param("versionIds") List<Long> versionIds);

    @Delete("delete from contract_template_signing_policy where app_id = #{appId} and template_version_id = #{versionId}")
    int deletePolicy(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Delete("""
            delete from contract_template_signing_policy
            where app_id = #{appId}
              and template_version_id in (
                  select id from contract_template_version
                  where app_id = #{appId} and template_id = #{templateId}
              )
            """)
    int deleteTemplatePolicies(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Delete("delete from contract_template_entity_option where app_id = #{appId} and template_version_id = #{versionId}")
    int deleteEntityOptions(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Delete("""
            delete from contract_template_entity_option
            where app_id = #{appId}
              and template_version_id in (
                  select id from contract_template_version
                  where app_id = #{appId} and template_id = #{templateId}
              )
            """)
    int deleteTemplateEntityOptions(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Delete("delete from contract_template_signer_option where app_id = #{appId} and template_version_id = #{versionId}")
    int deleteSignerOptions(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Delete("""
            delete from contract_template_signer_option
            where app_id = #{appId}
              and template_version_id in (
                  select id from contract_template_version
                  where app_id = #{appId} and template_id = #{templateId}
              )
            """)
    int deleteTemplateSignerOptions(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Delete("delete from contract_template_seal_option where app_id = #{appId} and template_version_id = #{versionId}")
    int deleteSealOptions(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Delete("""
            delete from contract_template_seal_option
            where app_id = #{appId}
              and template_version_id in (
                  select id from contract_template_version
                  where app_id = #{appId} and template_id = #{templateId}
              )
            """)
    int deleteTemplateSealOptions(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Insert("""
            insert into contract_template_signing_policy (
                id, app_id, template_version_id, sign_mode, sign_deadline_days, allow_runtime_selection,
                created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{templateVersionId}, #{signMode}, #{signDeadlineDays},
                #{allowRuntimeSelection}, #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertPolicy(ContractTemplatePolicyEntity entity);

    @Insert("""
            insert into contract_template_entity_option (
                id, app_id, template_version_id, signing_entity_id, is_default, created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{templateVersionId}, #{referenceId}, #{defaultOption},
                #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertEntityOption(ContractTemplateOptionEntity entity);

    @Insert("""
            insert into contract_template_signer_option (
                id, app_id, template_version_id, entity_signer_id, is_default, created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{templateVersionId}, #{referenceId}, #{defaultOption},
                #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertSignerOption(ContractTemplateOptionEntity entity);

    @Insert("""
            insert into contract_template_seal_option (
                id, app_id, template_version_id, seal_profile_id, is_default, created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{templateVersionId}, #{referenceId}, #{defaultOption},
                #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertSealOption(ContractTemplateOptionEntity entity);
}
