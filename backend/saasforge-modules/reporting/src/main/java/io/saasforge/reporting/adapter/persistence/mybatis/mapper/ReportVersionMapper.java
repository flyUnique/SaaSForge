package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ReportVersionMapper {

    @Update("""
            update report_version set status='WITHDRAWN', updated_by=#{entity.updatedBy},
                updated_at=#{entity.updatedAt}, version_no=version_no+1
            where app_id=#{entity.appId} and id=#{entity.id} and report_definition_id=#{entity.reportDefinitionId}
                and status='ARCHIVED' and version_no=#{expectedVersionNo}
                and definition_content_digest=#{entity.definitionContentDigest} and updated_at<=#{entity.updatedAt}
            """)
    int withdrawNative(@Param("entity") ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Update("""
            update report_version set status = 'PUBLISHED', updated_by = #{entity.updatedBy},
                updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and report_definition_id = #{entity.reportDefinitionId}
              and version_no = #{expectedVersionNo} and status = 'ARCHIVED'
              and definition_content_digest = #{entity.definitionContentDigest}
              and updated_at <= #{entity.updatedAt}
            """)
    int restorePublished(@Param("entity") ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Insert("""
            insert into report_version (id, app_id, report_definition_id, revision_no, status, schema_version, definition_json,
                compiled_plan_json, definition_content_digest, compiled_plan_digest, renderer_key, renderer_contract_version,
                validation_json, installed_digest, created_by, updated_by, published_by, archived_by, sealed_by,
                created_at, updated_at, published_at, archived_at, sealed_at, version_no)
            values (#{id}, #{appId}, #{reportDefinitionId}, #{revisionNo}, #{status}, #{schemaVersion}, cast(#{definitionJson} as jsonb),
                cast(#{compiledPlanJson} as jsonb), #{definitionContentDigest}, #{compiledPlanDigest}, #{rendererKey},
                #{rendererContractVersion}, cast(#{validationJson} as jsonb), #{installedDigest}, #{createdBy}, #{updatedBy},
                #{publishedBy}, #{archivedBy}, #{sealedBy}, #{createdAt}, #{updatedAt}, #{publishedAt}, #{archivedAt},
                #{sealedAt}, #{versionNo})
            """)
    int insert(ReportVersionEntity entity);

    @Select("""
            select parent_content::text from report_version_seal
            where app_id = #{appId} and installation_id = #{installationId} and report_version_id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    String findInstalledParent(@Param("appId") Long appId, @Param("installationId") Long installationId,
            @Param("versionId") Long versionId);

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and id = #{id} and status <> 'SEALED'
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findById(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and id = #{id}
                and (status in ('PUBLISHED', 'ARCHIVED')
                    or (status = 'SEALED' and exists (
                        select 1 from report_version_seal seal
                        where seal.app_id = report_version.app_id
                          and seal.report_definition_id = report_version.report_definition_id
                          and seal.report_version_id = report_version.id
                          and seal.installed_digest = report_version.installed_digest
                          and seal.plan_revision is not null and seal.material_digest is not null
                          and seal.parent_content is not null
                          and seal.sealed_at = report_version.sealed_at
                          and seal.sealed_by is not distinct from report_version.sealed_by
                    )))
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findForRuntime(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            select coalesce(max(revision_no), 0) + 1
            from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int nextRevisionNo(
            @Param("appId") Long appId,
            @Param("reportDefinitionId") Long reportDefinitionId
    );

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion,
                validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId}
                and revision_no = #{revisionNo} and status <> 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findByRevision(
            @Param("appId") Long appId,
            @Param("reportDefinitionId") Long reportDefinitionId,
            @Param("revisionNo") int revisionNo
    );

    @Select("""
            select version.id, version.app_id as appId, version.report_definition_id as reportDefinitionId,
                version.revision_no as revisionNo, version.status, version.schema_version as schemaVersion,
                version.definition_json::text as definitionJson,
                version.compiled_plan_json::text as compiledPlanJson,
                version.definition_content_digest as definitionContentDigest,
                version.compiled_plan_digest as compiledPlanDigest,
                version.renderer_key as rendererKey,
                version.renderer_contract_version as rendererContractVersion,
                version.validation_json::text as validationJson,
                version.installed_digest as installedDigest,
                version.created_by as createdBy, version.updated_by as updatedBy,
                version.published_by as publishedBy, version.archived_by as archivedBy,
                version.sealed_by as sealedBy, version.created_at as createdAt,
                version.updated_at as updatedAt, version.published_at as publishedAt,
                version.archived_at as archivedAt, version.sealed_at as sealedAt,
                version.version_no as versionNo
            from report_version version
            join report_version_seal seal
              on seal.app_id = version.app_id and seal.report_version_id = version.id
            where version.app_id = #{appId} and seal.installation_id = #{installationId}
                and version.id = #{versionId} and version.status = 'SEALED'
                and seal.plan_revision is not null and seal.material_digest is not null and seal.parent_content is not null
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findInstalled(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select version.id, version.app_id as appId, version.report_definition_id as reportDefinitionId,
                version.revision_no as revisionNo, version.status, version.schema_version as schemaVersion,
                version.definition_json::text as definitionJson,
                version.compiled_plan_json::text as compiledPlanJson,
                version.definition_content_digest as definitionContentDigest,
                version.compiled_plan_digest as compiledPlanDigest,
                version.renderer_key as rendererKey,
                version.renderer_contract_version as rendererContractVersion,
                version.validation_json::text as validationJson,
                version.installed_digest as installedDigest,
                version.created_by as createdBy, version.updated_by as updatedBy,
                version.published_by as publishedBy, version.archived_by as archivedBy,
                version.sealed_by as sealedBy, version.created_at as createdAt,
                version.updated_at as updatedAt, version.published_at as publishedAt,
                version.archived_at as archivedAt, version.sealed_at as sealedAt,
                version.version_no as versionNo
            from report_version version
            join report_version_seal seal
              on seal.app_id = version.app_id and seal.report_version_id = version.id
            where version.app_id = #{appId} and seal.installation_id = #{installation.installationId}
                and seal.plan_revision = #{installation.planRevision} and seal.material_digest = #{installation.materialDigest}
                and seal.parent_content is not null and seal.step_key = #{stepKey} and version.status = 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findInstalledByStep(
            @Param("appId") Long appId,
            @Param("installation") NativeInstallationReference installation,
            @Param("stepKey") String stepKey
    );

    @Select("""
            select exists (select 1 from report_version_seal
                where app_id = #{appId} and report_version_id = #{versionId}
                    and installation_id = #{installation.installationId}
                    and plan_revision = #{installation.planRevision}
                    and material_digest = #{installation.materialDigest} and parent_content is not null)
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    boolean matchesPreparationReference(@Param("appId") Long appId,
            @Param("installation") NativeInstallationReference installation, @Param("versionId") Long versionId);

    @Insert("""
            insert into report_version_seal (
                app_id, installation_id, report_definition_id, report_version_id,
                step_key, installed_digest, sealed_by, sealed_at, parent_content, plan_revision, material_digest
            ) values (
                #{entity.appId}, #{installation.installationId}, #{entity.reportDefinitionId}, #{entity.id},
                #{stepKey}, #{entity.installedDigest}, #{entity.sealedBy}, #{entity.sealedAt}, cast(#{parentContent} as jsonb),
                #{installation.planRevision}, #{installation.materialDigest}
            )
            """)
    int insertSeal(
            @Param("entity") ReportVersionEntity entity,
            @Param("installation") NativeInstallationReference installation,
            @Param("stepKey") String stepKey, @Param("parentContent") String parentContent
    );

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and id = #{id} and version_no = #{expectedVersionNo} and status = 'PUBLISHED'
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findPublishedByIdAndVersion(@Param("appId") Long appId, @Param("id") Long id,
                                                    @Param("expectedVersionNo") long expectedVersionNo);

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version where app_id = #{appId} and report_definition_id = #{reportDefinitionId} and status = 'DRAFT'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findCurrentDraft(@Param("appId") Long appId, @Param("reportDefinitionId") Long reportDefinitionId);

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId} and status = 'DRAFT'
            for update
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findCurrentDraftForUpdate(
            @Param("appId") Long appId,
            @Param("reportDefinitionId") Long reportDefinitionId
    );

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, definition_json::text as definitionJson, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId}
                and status <> 'SEALED'
            order by revision_no desc, id desc limit #{limit} offset #{offset}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<ReportVersionEntity> pageByDefinition(@Param("appId") Long appId, @Param("reportDefinitionId") Long reportDefinitionId,
                                               @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            select count(*) from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId}
                and status <> 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countByDefinition(@Param("appId") Long appId, @Param("reportDefinitionId") Long reportDefinitionId);

    @Update("""
            update report_version set schema_version = #{entity.schemaVersion}, definition_json = cast(#{entity.definitionJson} as jsonb),
                definition_content_digest = #{entity.definitionContentDigest}, compiled_plan_json = null, compiled_plan_digest = null,
                validation_json = null, updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and status = 'DRAFT' and version_no = #{expectedVersionNo}
            """)
    int updateDraft(ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Update("""
            update report_version set compiled_plan_json = cast(#{entity.compiledPlanJson} as jsonb),
                compiled_plan_digest = #{entity.compiledPlanDigest}, validation_json = cast(#{entity.validationJson} as jsonb),
                updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and status = 'DRAFT'
                and definition_content_digest = #{entity.definitionContentDigest} and version_no = #{expectedVersionNo}
            """)
    int saveValidation(ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Update("""
            update report_version set status = 'PUBLISHED', published_by = #{entity.publishedBy}, published_at = #{entity.publishedAt},
                updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and status = 'DRAFT' and version_no = #{expectedVersionNo}
                and compiled_plan_json is not null and definition_content_digest is not null and compiled_plan_digest is not null
            """)
    int publish(ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Update("""
            update report_version set status = 'ARCHIVED', archived_by = #{entity.archivedBy}, archived_at = #{entity.archivedAt},
                updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and status = 'PUBLISHED' and version_no = #{expectedVersionNo}
            """)
    int archive(ReportVersionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Delete("delete from report_version where app_id = #{appId} and id = #{id} and status = 'DRAFT' and version_no = #{expectedVersionNo}")
    int deleteDraft(@Param("appId") Long appId, @Param("id") Long id, @Param("expectedVersionNo") long expectedVersionNo);


    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and id = #{id} and status <> 'SEALED'
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findByIdDescriptor(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and id = #{id}
                and (status in ('PUBLISHED', 'ARCHIVED')
                    or (status = 'SEALED' and exists (
                        select 1 from report_version_seal seal
                        where seal.app_id = report_version.app_id
                          and seal.report_definition_id = report_version.report_definition_id
                          and seal.report_version_id = report_version.id
                          and seal.installed_digest = report_version.installed_digest
                          and seal.plan_revision is not null and seal.material_digest is not null
                          and seal.parent_content is not null
                          and seal.sealed_at = report_version.sealed_at
                          and seal.sealed_by is not distinct from report_version.sealed_by
                    )))
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findForRuntimeDescriptor(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            select version.id, version.app_id as appId, version.report_definition_id as reportDefinitionId,
                version.revision_no as revisionNo, version.status, version.schema_version as schemaVersion,
                version.compiled_plan_json::text as compiledPlanJson,
                version.definition_content_digest as definitionContentDigest,
                version.compiled_plan_digest as compiledPlanDigest,
                version.renderer_key as rendererKey,
                version.renderer_contract_version as rendererContractVersion,
                version.validation_json::text as validationJson,
                version.installed_digest as installedDigest,
                version.created_by as createdBy, version.updated_by as updatedBy,
                version.published_by as publishedBy, version.archived_by as archivedBy,
                version.sealed_by as sealedBy, version.created_at as createdAt,
                version.updated_at as updatedAt, version.published_at as publishedAt,
                version.archived_at as archivedAt, version.sealed_at as sealedAt,
                version.version_no as versionNo
            from report_version version
            join report_version_seal seal
              on seal.app_id = version.app_id and seal.report_version_id = version.id
            where version.app_id = #{appId} and seal.installation_id = #{installationId}
                and version.id = #{versionId} and version.status = 'SEALED'
                and seal.plan_revision is not null and seal.material_digest is not null and seal.parent_content is not null
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findInstalledDescriptor(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion,
                validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version
            where app_id = #{appId} and report_definition_id = #{reportDefinitionId}
                and revision_no = #{revisionNo} and status <> 'SEALED'
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findByRevisionDescriptor(
            @Param("appId") Long appId,
            @Param("reportDefinitionId") Long reportDefinitionId,
            @Param("revisionNo") int revisionNo
    );

    @Select("""
            select id, app_id as appId, report_definition_id as reportDefinitionId, revision_no as revisionNo, status,
                schema_version as schemaVersion, compiled_plan_json::text as compiledPlanJson,
                definition_content_digest as definitionContentDigest, compiled_plan_digest as compiledPlanDigest,
                renderer_key as rendererKey, renderer_contract_version as rendererContractVersion, validation_json::text as validationJson, installed_digest as installedDigest,
                created_by as createdBy, updated_by as updatedBy, published_by as publishedBy, archived_by as archivedBy,
                sealed_by as sealedBy, created_at as createdAt, updated_at as updatedAt, published_at as publishedAt,
                archived_at as archivedAt, sealed_at as sealedAt, version_no as versionNo
            from report_version where app_id = #{appId} and report_definition_id = #{reportDefinitionId} and status = 'DRAFT'
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportVersionEntity findCurrentDraftDescriptor(@Param("appId") Long appId, @Param("reportDefinitionId") Long reportDefinitionId);

    @Select("""
            <script>
            select id, app_id as appId, report_definition_id as reportDefinitionId, version_no as versionNo, definition_content_digest as definitionContentDigest, definition_json::text as definitionJson from report_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and report_definition_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<ReportVersionEntity> findExactBodies(@Param("references") List<io.saasforge.metadatachange.core.MetadataContentReference> references);

}
