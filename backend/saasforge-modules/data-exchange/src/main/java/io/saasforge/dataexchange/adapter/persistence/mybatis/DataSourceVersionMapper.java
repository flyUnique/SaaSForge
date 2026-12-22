package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface DataSourceVersionMapper extends BaseMapper<DataSourceVersionEntity> {
    String VERSION_COLUMNS = """
            v.id, v.data_source_id, v.version_no, v.source, v.database_type, v.credential_mode, v.config_ref,
            v.connection_config, v.resource_policy, v.tenant_isolation_mode, v.content_digest, v.status,
            v.created_by, v.last_edited_by, v.submitted_by, v.approved_by, v.created_at, v.submitted_at, v.decided_at,
            v.archive_reason, v.pinned_execution_allowed, v.code_registration_actor_type, v.code_registration_actor_id,
            v.code_registration_execution_ref, v.code_registration_at, v.code_publication_actor_type,
            v.code_publication_actor_id, v.code_publication_execution_ref, v.code_publication_at,
            v.code_retirement_actor_type, v.code_retirement_actor_id, v.code_retirement_execution_ref, v.code_retirement_at
            """;

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v join exchange_data_source p on p.id=v.data_source_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectExactRevision(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);

    @Update("""
            update exchange_data_source_version set status='PUBLISHED', archive_reason=null
            where id=#{versionId} and data_source_id=#{resourceId} and content_digest=#{digest}
                and source='ONLINE' and status='ARCHIVED' and archive_reason='SUPERSEDED' and pinned_execution_allowed=true
                and exists(select 1 from exchange_data_source p where p.id=#{resourceId} and p.app_id=#{appId})
            """)
    int restoreSuperseded(@Param("appId") Long appId, @Param("resourceId") Long resourceId,
            @Param("versionId") Long versionId, @Param("digest") String digest);

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source p on p.id = v.data_source_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            order by v.version_no desc, v.id desc limit #{limit} offset #{offset}
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<DataSourceVersionEntity> selectExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId,
            @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            select count(*) from exchange_data_source_version v
            join exchange_data_source p on p.id = v.data_source_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId);

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source p on p.id = v.data_source_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectExactHistoryVersion(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);


    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'APP'
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectPlatformVersion(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionByDigest(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("contentDigest") String contentDigest
    );

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.id = #{versionId}
              and v.content_digest = #{contentDigest}
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionForAcquisition(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("versionId") Long versionId,
            @Param("contentDigest") String contentDigest
    );

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'TENANT'
              and d.tenant_id = #{tenantId}
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.status = 'PENDING_REVIEW'
            order by v.version_no desc, v.id desc
            limit 1
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectLatestPendingReviewVersion(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId
    );

    @Select("""
            select coalesce(max(version_no), 0) + 1
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int selectNextVersionNo(@Param("appId") Long appId, @Param("dataSourceId") Long dataSourceId);

    @Update("""
            update exchange_data_source_version
            set database_type = #{version.databaseType},
                credential_mode = #{version.credentialMode},
                config_ref = #{version.configRef},
                connection_config = #{version.connectionConfigJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                resource_policy = #{version.resourcePolicyJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                tenant_isolation_mode = #{version.tenantIsolationMode},
                secret_ciphertext = #{version.secretCiphertext},
                secret_iv = #{version.secretIv},
                secret_key_version = #{version.secretKeyVersion},
                content_digest = #{version.contentDigest},
                last_edited_by = #{version.lastEditedBy}
            where id = #{version.id}
              and data_source_id = #{version.dataSourceId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = 'DRAFT'
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_data_source d
                  where d.id = #{version.dataSourceId}
                    and d.app_id = #{appId}
              )
            """)
    int updateDraft(
            @Param("appId") Long appId,
            @Param("version") DataSourceVersionEntity version,
            @Param("expectedDigest") String expectedDigest
    );

    @Update("""
            update exchange_data_source_version
            set status = #{version.status},
                archive_reason = #{version.archiveReason},
                pinned_execution_allowed = #{version.pinnedExecutionAllowed},
                submitted_by = #{version.submittedBy},
                approved_by = #{version.approvedBy},
                submitted_at = #{version.submittedAt},
                decided_at = #{version.decidedAt},
                code_retirement_actor_type = #{version.codeRetirementActorType},
                code_retirement_actor_id = #{version.codeRetirementActorId},
                code_retirement_execution_ref = #{version.codeRetirementExecutionRef},
                code_retirement_at = #{version.codeRetirementAt}
            where id = #{version.id}
              and data_source_id = #{version.dataSourceId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = #{expectedStatus}
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_data_source d
                  where d.id = #{version.dataSourceId}
                    and d.app_id = #{appId}
              )
            """)
    int transitionVersion(
            @Param("appId") Long appId,
            @Param("version") DataSourceVersionEntity version,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedDigest") String expectedDigest
    );

    @Update("""
            update exchange_data_source_version
            set archive_reason = #{version.archiveReason},
                pinned_execution_allowed = #{version.pinnedExecutionAllowed}
            where id = #{version.id}
              and status = 'ARCHIVED'
              and archive_reason = #{expectedArchiveReason}
              and pinned_execution_allowed = true
              and exists (
                  select 1
                  from exchange_data_source d
                  where d.id = #{version.dataSourceId}
                    and d.app_id = #{appId}
              )
            """)
    int tightenExecutionPolicy(
            @Param("appId") Long appId,
            @Param("version") DataSourceVersionEntity version,
            @Param("expectedArchiveReason") String expectedArchiveReason
    );

    @Select("""
            select\s""" + VERSION_COLUMNS + """
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and (
                (d.metadata_scope = 'TENANT' and d.tenant_id = #{tenantId})
                or (
                    d.metadata_scope = 'APP'
                    and exists (
                        select 1
                        from exchange_data_source_tenant_grant g
                        where g.data_source_id = d.id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @ResultMap("mybatis-plus_DataSourceVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVisibleVersion(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                p.app_id as ownerAppId,
                p.tenant_id as ownerTenantId, p.metadata_scope as ownerScope
            from exchange_data_source_version v join exchange_data_source p on p.id=v.data_source_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectExactRevisionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                p.app_id as ownerAppId,
                p.tenant_id as ownerTenantId, p.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source p on p.id = v.data_source_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectExactHistoryVersionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectPlatformVersionDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionByDigestDescriptor(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("contentDigest") String contentDigest
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.id = #{versionId}
              and v.content_digest = #{contentDigest}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionForAcquisitionDescriptor(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("versionId") Long versionId,
            @Param("contentDigest") String contentDigest
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'TENANT'
              and d.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVersionForManagementDescriptor(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.data_source_id = #{dataSourceId}
              and d.app_id = #{appId}
              and v.status = 'PENDING_REVIEW'
            order by v.version_no desc, v.id desc
            limit 1
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectLatestPendingReviewVersionDescriptor(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.tenant_isolation_mode as tenantIsolationMode,
                d.app_id as ownerAppId,
                d.tenant_id as ownerTenantId, d.metadata_scope as ownerScope
            from exchange_data_source_version v
            join exchange_data_source d on d.id = v.data_source_id
            where v.id = #{versionId}
              and d.app_id = #{appId}
              and (
                (d.metadata_scope = 'TENANT' and d.tenant_id = #{tenantId})
                or (
                    d.metadata_scope = 'APP'
                    and exists (
                        select 1
                        from exchange_data_source_tenant_grant g
                        where g.data_source_id = d.id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceVersionEntity selectVisibleVersionDescriptor(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.data_source_id as dataSourceId, v.database_type as databaseType,
                v.credential_mode as credentialMode, v.config_ref as configRef, v.connection_config::text as connectionConfigJson, v.resource_policy::text as resourcePolicyJson,
                v.tenant_isolation_mode as tenantIsolationMode,
                p.app_id as ownerAppId, p.tenant_id as ownerTenantId, p.metadata_scope as ownerScope
            from exchange_data_source_version v join exchange_data_source p on p.id=v.data_source_id where
            <foreach collection='references' item='ref' separator=' or '>(p.app_id=#{ref.identity.appId} and p.id=cast(#{ref.identity.resourceKey} as bigint) and v.id=#{ref.versionId} and v.content_digest=#{ref.contentRevision} and ((#{ref.identity.tenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null) or (p.metadata_scope='TENANT' and p.tenant_id=#{ref.identity.tenantId,jdbcType=BIGINT})))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<DataSourceVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}
