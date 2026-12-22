package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface TemplateVersionMapper extends BaseMapper<TemplateVersionEntity> {
    @Select("""
            select v.* from exchange_template_version v join exchange_template p on p.id=v.template_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectExactRevision(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);

    @Update("""
            update exchange_template_version set status='PUBLISHED'
            where id=#{versionId} and template_id=#{qualification.resourceId} and content_digest=#{digest}
                and source='ONLINE' and status='ARCHIVED'
                and exists(select 1 from exchange_template p where p.id=#{qualification.resourceId} and p.app_id=#{appId})
                and exists(select 1 from exchange_installation_publication a
                    where a.app_id=#{appId} and a.resource_type='TEMPLATE' and a.resource_id=#{qualification.resourceId}
                        and a.version_id=#{qualification.replacementVersionId} and a.disposition='CURRENT'
                        and a.published_at=#{qualification.replacedAt}
                        and a.snapshot_json->'before'->>'currentPublishedVersionId'=#{versionId}::text)
            """)
    int restoreSuperseded(@Param("appId") Long appId, @Param("versionId") Long versionId, @Param("digest") String digest,
            @Param("qualification") io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession qualification);

    @Select("""
            select v.* from exchange_template_version v
            join exchange_template p on p.id = v.template_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            order by v.version_no desc, v.id desc limit #{limit} offset #{offset}
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<TemplateVersionEntity> selectExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId,
            @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            select count(*) from exchange_template_version v
            join exchange_template p on p.id = v.template_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId);

    @Select("""
            select v.* from exchange_template_version v
            join exchange_template p on p.id = v.template_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectExactHistoryVersion(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);


    @Select("""
            select v.*
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'APP'
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectPlatformVersion(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("""
            select v.*
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.template_id = #{templateId}
              and t.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVersionByDigest(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("contentDigest") String contentDigest
    );

    @Select("""
            select v.*
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'TENANT'
              and t.tenant_id = #{tenantId}
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVersionForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select coalesce(max(version_no), 0) + 1
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.template_id = #{templateId}
              and t.app_id = #{appId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int selectNextVersionNo(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Update("""
            update exchange_template_version
            set processing_mode = #{version.processingMode},
                template_file_code = #{version.templateFileCode},
                query_version_id = #{version.queryVersionId},
                import_handler_code = #{version.importHandlerCode},
                import_commit_mode = #{version.importCommitMode},
                import_execution_mode = #{version.importExecutionMode},
                definition = #{version.definitionJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                max_rows = #{version.maxRows},
                timeout_seconds = #{version.timeoutSeconds},
                content_digest = #{version.contentDigest},
                last_edited_by = #{version.lastEditedBy}
            where id = #{version.id}
              and template_id = #{version.templateId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = 'DRAFT'
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_template t
                  where t.id = #{version.templateId}
                    and t.app_id = #{appId}
              )
            """)
    int updateDraft(
            @Param("appId") Long appId,
            @Param("version") TemplateVersionEntity version,
            @Param("expectedDigest") String expectedDigest
    );

    @Update("""
            update exchange_template_version
            set status = #{version.status},
                submitted_by = #{version.submittedBy},
                approved_by = #{version.approvedBy},
                submitted_at = #{version.submittedAt},
                decided_at = #{version.decidedAt},
                code_retirement_actor_type = #{version.codeRetirementActorType},
                code_retirement_actor_id = #{version.codeRetirementActorId},
                code_retirement_execution_ref = #{version.codeRetirementExecutionRef},
                code_retirement_at = #{version.codeRetirementAt}
            where id = #{version.id}
              and template_id = #{version.templateId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = #{expectedStatus}
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_template t
                  where t.id = #{version.templateId}
                    and t.app_id = #{appId}
              )
            """)
    int transitionVersion(
            @Param("appId") Long appId,
            @Param("version") TemplateVersionEntity version,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedDigest") String expectedDigest
    );

    @Select("""
            select v.*
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and (
                (t.metadata_scope = 'TENANT' and t.tenant_id = #{tenantId})
                or (
                    t.metadata_scope = 'APP'
                    and (
                        (
                            v.query_version_id is null
                            and t.direction = 'IMPORT'
                            and v.processing_mode = 'STRICT_TEMPLATE'
                            and nullif(btrim(v.template_file_code), '') is not null
                            and nullif(btrim(v.import_handler_code), '') is not null
                            and v.import_commit_mode is not null
                            and v.import_execution_mode is not null
                        )
                        or (
                            t.direction = 'EXPORT'
                            and v.query_version_id is not null
                            and (
                                (v.processing_mode = 'DIRECT_WRITE'
                                    and v.template_file_code is null)
                                or (v.processing_mode = 'TEMPLATE_FILL'
                                    and nullif(btrim(v.template_file_code), '') is not null)
                            )
                            and v.import_handler_code is null
                            and v.import_commit_mode is null
                            and v.import_execution_mode is null
                            and exists (
                                select 1
                                from exchange_query_version qv
                                join exchange_query q
                                  on q.id = qv.query_id
                                 and q.metadata_scope = 'APP'
                                 and q.app_id = t.app_id
                                join exchange_data_source_version dsv
                                  on dsv.id = qv.data_source_version_id
                                join exchange_data_source ds
                                  on ds.id = dsv.data_source_id
                                 and ds.metadata_scope = 'APP'
                                 and ds.app_id = t.app_id
                                join exchange_data_source_tenant_grant g
                                  on g.data_source_id = dsv.data_source_id
                                where qv.id = v.query_version_id
                                  and g.tenant_id = #{tenantId}
                            )
                        )
                    )
                )
              )
            """)
    @ResultMap("mybatis-plus_TemplateVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVisibleVersion(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId, p.metadata_scope as ownerScope
            from exchange_template_version v join exchange_template p on p.id=v.template_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectExactRevisionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId, p.metadata_scope as ownerScope
            from exchange_template_version v
            join exchange_template p on p.id = v.template_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectExactHistoryVersionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, t.app_id as ownerAppId, t.tenant_id as ownerTenantId, t.metadata_scope as ownerScope
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectPlatformVersionDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, t.app_id as ownerAppId, t.tenant_id as ownerTenantId, t.metadata_scope as ownerScope
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.template_id = #{templateId}
              and t.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVersionByDigestDescriptor(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("contentDigest") String contentDigest
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, t.app_id as ownerAppId, t.tenant_id as ownerTenantId, t.metadata_scope as ownerScope
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'TENANT'
              and t.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVersionForManagementDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.max_rows as maxRows,
                v.timeout_seconds as timeoutSeconds, t.app_id as ownerAppId, t.tenant_id as ownerTenantId, t.metadata_scope as ownerScope
            from exchange_template_version v
            join exchange_template t on t.id = v.template_id
            where v.id = #{versionId}
              and t.app_id = #{appId}
              and (
                (t.metadata_scope = 'TENANT' and t.tenant_id = #{tenantId})
                or (
                    t.metadata_scope = 'APP'
                    and (
                        (
                            v.query_version_id is null
                            and t.direction = 'IMPORT'
                            and v.processing_mode = 'STRICT_TEMPLATE'
                            and nullif(btrim(v.template_file_code), '') is not null
                            and nullif(btrim(v.import_handler_code), '') is not null
                            and v.import_commit_mode is not null
                            and v.import_execution_mode is not null
                        )
                        or (
                            t.direction = 'EXPORT'
                            and v.query_version_id is not null
                            and (
                                (v.processing_mode = 'DIRECT_WRITE'
                                    and v.template_file_code is null)
                                or (v.processing_mode = 'TEMPLATE_FILL'
                                    and nullif(btrim(v.template_file_code), '') is not null)
                            )
                            and v.import_handler_code is null
                            and v.import_commit_mode is null
                            and v.import_execution_mode is null
                            and exists (
                                select 1
                                from exchange_query_version qv
                                join exchange_query q
                                  on q.id = qv.query_id
                                 and q.metadata_scope = 'APP'
                                 and q.app_id = t.app_id
                                join exchange_data_source_version dsv
                                  on dsv.id = qv.data_source_version_id
                                join exchange_data_source ds
                                  on ds.id = dsv.data_source_id
                                 and ds.metadata_scope = 'APP'
                                 and ds.app_id = t.app_id
                                join exchange_data_source_tenant_grant g
                                  on g.data_source_id = dsv.data_source_id
                                where qv.id = v.query_version_id
                                  and g.tenant_id = #{tenantId}
                            )
                        )
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateVersionEntity selectVisibleVersionDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );
    @Select("""
            <script>
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.template_id as templateId, v.processing_mode as processingMode, v.template_file_code as templateFileCode, v.query_version_id as queryVersionId,
                v.import_handler_code as importHandlerCode, v.import_commit_mode as importCommitMode, v.import_execution_mode as importExecutionMode, v.definition::text as definitionJson,
                v.max_rows as maxRows, v.timeout_seconds as timeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId,
                p.metadata_scope as ownerScope
            from exchange_template_version v join exchange_template p on p.id=v.template_id where
            <foreach collection='references' item='ref' separator=' or '>(p.app_id=#{ref.identity.appId} and p.id=cast(#{ref.identity.resourceKey} as bigint) and v.id=#{ref.versionId} and v.content_digest=#{ref.contentRevision} and ((#{ref.identity.tenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null) or (p.metadata_scope='TENANT' and p.tenant_id=#{ref.identity.tenantId,jdbcType=BIGINT})))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<TemplateVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}
