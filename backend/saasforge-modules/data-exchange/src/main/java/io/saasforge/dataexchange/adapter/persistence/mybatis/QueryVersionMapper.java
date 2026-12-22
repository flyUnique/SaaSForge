package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

public interface QueryVersionMapper extends BaseMapper<QueryVersionEntity> {
    @Select("""
            select v.* from exchange_query_version v join exchange_query p on p.id=v.query_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectExactRevision(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);

    @Select("""
            select v.* from exchange_query_version v
            join exchange_query p on p.id = v.query_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            order by v.version_no desc, v.id desc limit #{limit} offset #{offset}
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<QueryVersionEntity> selectExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId,
            @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            select count(*) from exchange_query_version v
            join exchange_query p on p.id = v.query_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countExactHistory(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId);

    @Select("""
            select v.* from exchange_query_version v
            join exchange_query p on p.id = v.query_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectExactHistoryVersion(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);


    @Select("""
            select v.*
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectPlatformVersion(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("""
            select v.*
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.query_id = #{queryId}
              and v.version_no = #{revisionNo}
              and q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectPlatformVersionByRevision(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("revisionNo") int revisionNo
    );

    @Select("""
            select v.*
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.query_id = #{queryId}
              and q.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVersionByDigest(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("contentDigest") String contentDigest
    );

    @Select("""
            select coalesce(max(version_no), 0) + 1
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.query_id = #{queryId}
              and q.app_id = #{appId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int selectNextVersionNo(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select v.*
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'TENANT'
              and q.tenant_id = #{tenantId}
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVersionForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select v.id
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where q.id = #{queryId}
              and q.app_id = #{appId}
              and (q.metadata_scope = 'APP' or (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId}))
              and v.status in ('DRAFT', 'PENDING_REVIEW')
            order by v.version_no desc
            limit 1
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long selectLatestOpenVersionIdForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("queryId") Long queryId
    );

    @Update("""
            update exchange_query_version
            set query_sql = #{version.sql},
                data_scope = #{version.dataScope},
                data_source_id = #{version.dataSourceId},
                data_source_version_id = #{version.dataSourceVersionId},
                data_source_version_digest = #{version.dataSourceVersionDigest},
                security_scope_contract = #{version.securityScopeContractJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                security_scope_contract_digest = #{version.securityScopeContractDigest},
                parameter_schema = #{version.parameterSchemaJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                output_schema = #{version.outputSchemaJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                max_rows = #{version.maxRows},
                query_timeout_seconds = #{version.queryTimeoutSeconds},
                content_digest = #{version.contentDigest},
                last_edited_by = #{version.lastEditedBy}
            where id = #{version.id}
              and query_id = #{version.queryId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = 'DRAFT'
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_query q
                  where q.id = #{version.queryId}
                    and q.app_id = #{appId}
              )
            """)
    int updateDraft(
            @Param("appId") Long appId,
            @Param("version") QueryVersionEntity version,
            @Param("expectedDigest") String expectedDigest
    );

    @Update("""
            update exchange_query_version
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
              and query_id = #{version.queryId}
              and version_no = #{version.versionNo}
              and source = #{version.source}
              and status = #{expectedStatus}
              and content_digest = #{expectedDigest}
              and exists (
                  select 1
                  from exchange_query q
                  where q.id = #{version.queryId}
                    and q.app_id = #{appId}
              )
            """)
    int transitionVersion(
            @Param("appId") Long appId,
            @Param("version") QueryVersionEntity version,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedDigest") String expectedDigest
    );

    @Update("""
            update exchange_query_version set status = 'PUBLISHED', archive_reason = null
            where id = #{versionId} and query_id = #{queryId} and content_digest = #{digest}
              and source = 'ONLINE' and status = 'ARCHIVED' and archive_reason = 'SUPERSEDED'
              and pinned_execution_allowed = true
              and exists (select 1 from exchange_query q where q.id = #{queryId} and q.app_id = #{appId})
            """)
    int restoreSuperseded(@Param("appId") Long appId, @Param("versionId") Long versionId,
            @Param("queryId") Long queryId, @Param("digest") String digest);

    @Update("""
            update exchange_query_version
            set archive_reason = #{version.archiveReason},
                pinned_execution_allowed = #{version.pinnedExecutionAllowed}
            where id = #{version.id}
              and status = 'ARCHIVED'
              and archive_reason = #{expectedArchiveReason}
              and pinned_execution_allowed = true
              and exists (
                  select 1
                  from exchange_query q
                  where q.id = #{version.queryId}
                    and q.app_id = #{appId}
              )
            """)
    int tightenExecutionPolicy(
            @Param("appId") Long appId,
            @Param("version") QueryVersionEntity version,
            @Param("expectedArchiveReason") String expectedArchiveReason
    );

    @Select("""
            select v.*
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and (
                (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId})
                or (
                    q.metadata_scope = 'APP'
                    and exists (
                        select 1
                        from exchange_data_source_version dsv
                        join exchange_data_source ds
                          on ds.id = dsv.data_source_id
                         and ds.metadata_scope = 'APP'
                         and ds.app_id = q.app_id
                        join exchange_data_source_tenant_grant g
                          on g.data_source_id = dsv.data_source_id
                        where dsv.id = v.data_source_version_id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @ResultMap("mybatis-plus_QueryVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVisibleVersion(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId,
                p.metadata_scope as ownerScope
            from exchange_query_version v join exchange_query p on p.id=v.query_id
            where p.app_id=#{appId} and p.id=#{resourceId} and v.version_no=#{revisionNo}
                and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null)
                    or (p.metadata_scope='TENANT' and p.tenant_id=#{ownerTenantId,jdbcType=BIGINT}))
                and v.status != 'SEALED'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectExactRevisionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceId") Long resourceId, @Param("revisionNo") int revisionNo);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId,
                p.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query p on p.id = v.query_id
            where p.app_id = #{appId} and p.id = #{resourceId}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
              and v.status != 'SEALED'  and v.id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectExactHistoryVersionDescriptor(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId, @Param("resourceId") Long resourceId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, q.app_id as ownerAppId, q.tenant_id as ownerTenantId,
                q.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectPlatformVersionDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId);
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, q.app_id as ownerAppId, q.tenant_id as ownerTenantId,
                q.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.query_id = #{queryId}
              and v.version_no = #{revisionNo}
              and q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectPlatformVersionByRevisionDescriptor(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("revisionNo") int revisionNo
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, q.app_id as ownerAppId, q.tenant_id as ownerTenantId,
                q.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.query_id = #{queryId}
              and q.app_id = #{appId}
              and v.content_digest = #{contentDigest}
            order by v.version_no desc
            limit 1
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVersionByDigestDescriptor(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("contentDigest") String contentDigest
    );
    @Select("""
            select v.id as id, v.version_no as versionNo, v.source as source, v.content_digest as contentDigest,
                v.status as status, v.created_by as createdBy, v.last_edited_by as lastEditedBy, v.submitted_by as submittedBy,
                v.approved_by as approvedBy, v.created_at as createdAt, v.submitted_at as submittedAt, v.decided_at as decidedAt,
                v.code_registration_actor_type as codeRegistrationActorType, v.code_registration_actor_id as codeRegistrationActorId, v.code_registration_execution_ref as codeRegistrationExecutionRef, v.code_registration_at as codeRegistrationAt,
                v.code_publication_actor_type as codePublicationActorType, v.code_publication_actor_id as codePublicationActorId, v.code_publication_execution_ref as codePublicationExecutionRef, v.code_publication_at as codePublicationAt,
                v.code_retirement_actor_type as codeRetirementActorType, v.code_retirement_actor_id as codeRetirementActorId, v.code_retirement_execution_ref as codeRetirementExecutionRef, v.code_retirement_at as codeRetirementAt,
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, q.app_id as ownerAppId, q.tenant_id as ownerTenantId,
                q.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'TENANT'
              and q.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVersionForManagementDescriptor(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.data_scope as dataScope,
                v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest, v.security_scope_contract_digest as securityScopeContractDigest,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, q.app_id as ownerAppId, q.tenant_id as ownerTenantId,
                q.metadata_scope as ownerScope
            from exchange_query_version v
            join exchange_query q on q.id = v.query_id
            where v.id = #{versionId}
              and q.app_id = #{appId}
              and (
                (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId})
                or (
                    q.metadata_scope = 'APP'
                    and exists (
                        select 1
                        from exchange_data_source_version dsv
                        join exchange_data_source ds
                          on ds.id = dsv.data_source_id
                         and ds.metadata_scope = 'APP'
                         and ds.app_id = q.app_id
                        join exchange_data_source_tenant_grant g
                          on g.data_source_id = dsv.data_source_id
                        where dsv.id = v.data_source_version_id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryVersionEntity selectVisibleVersionDescriptor(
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
                v.archive_reason as archiveReason, v.pinned_execution_allowed as pinnedExecutionAllowed, v.query_id as queryId, v.query_sql as sql,
                v.data_scope as dataScope, v.data_source_id as dataSourceId, v.data_source_version_id as dataSourceVersionId, v.data_source_version_digest as dataSourceVersionDigest,
                v.security_scope_contract::text as securityScopeContractJson, v.security_scope_contract_digest as securityScopeContractDigest, v.parameter_schema::text as parameterSchemaJson, v.output_schema::text as outputSchemaJson,
                v.max_rows as maxRows, v.query_timeout_seconds as queryTimeoutSeconds, p.app_id as ownerAppId, p.tenant_id as ownerTenantId,
                p.metadata_scope as ownerScope
            from exchange_query_version v join exchange_query p on p.id=v.query_id where
            <foreach collection='references' item='ref' separator=' or '>(p.app_id=#{ref.identity.appId} and p.id=cast(#{ref.identity.resourceKey} as bigint) and v.id=#{ref.versionId} and v.content_digest=#{ref.contentRevision} and ((#{ref.identity.tenantId,jdbcType=BIGINT} is null and p.metadata_scope='APP' and p.tenant_id is null) or (p.metadata_scope='TENANT' and p.tenant_id=#{ref.identity.tenantId,jdbcType=BIGINT})))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<QueryVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}
