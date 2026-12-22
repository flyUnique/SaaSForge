package io.saasforge.dataexchange.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

public interface DataSourceConfigurationRevisionMapper {
    @Select("""
            select r.id from exchange_data_source_config_revision r
            join exchange_data_source s on s.app_id=r.app_id and s.id=r.data_source_id
            join exchange_data_source_version v on v.id=r.data_source_version_id and v.data_source_id=s.id
            where r.app_id=#{owner.appId} and v.id=#{versionId} and r.data_source_version_digest=v.content_digest
                and ((#{owner.scope}='APP' and s.metadata_scope='APP' and s.tenant_id is null)
                    or (#{owner.scope}='TENANT' and s.metadata_scope='TENANT' and s.tenant_id=#{owner.tenantId,jdbcType=BIGINT}))
            order by r.created_at desc,r.id desc limit 1
            """)
    Long selectLatestOwnedRevisionId(@Param("owner") io.saasforge.metadata.installation.NativeMetadataOwner owner,
            @Param("versionId") Long versionId);


    // Publication updates the version before the source parent. Both fixed revision locks use that order.
    @Select("""
            select r.id from exchange_data_source_config_revision r
            join exchange_data_source s on s.app_id=r.app_id and s.id=r.data_source_id
            join exchange_data_source_version v on v.data_source_id=s.id and v.id=r.data_source_version_id
            where r.app_id=#{owner.appId} and r.id=#{revisionId}
              and r.metadata_scope=s.metadata_scope and r.tenant_id is not distinct from s.tenant_id
              and r.data_source_version_digest=v.content_digest
              and ((#{owner.scope}='APP' and s.metadata_scope='APP' and s.tenant_id is null)
                or (#{owner.scope}='TENANT' and s.metadata_scope='TENANT' and s.tenant_id=#{owner.tenantId,jdbcType=BIGINT}))
            for update of r,v,s
            """)
    Long lockOwnedRevision(@Param("owner") io.saasforge.metadata.installation.NativeMetadataOwner owner,
                           @Param("revisionId") Long revisionId);

    @Select("""
            select r.id as config_revision_id, r.data_source_version_id, d.data_source_code
            from exchange_data_source_config_revision r
            join exchange_data_source d on d.app_id = r.app_id and d.id = r.data_source_id
            join exchange_data_source_version v on v.data_source_id = d.id and v.id = r.data_source_version_id
            where r.app_id = #{appId} and r.revoked_at is null and d.enabled = true
              and v.status in ('PUBLISHED','ARCHIVED') and v.pinned_execution_allowed = true
              and (#{ownerScope} = 'TENANT' and d.metadata_scope = 'TENANT' and d.tenant_id = #{ownerTenantId}
                or d.metadata_scope = 'APP' and exists (
                    select 1 from exchange_data_source_tenant_grant g where g.data_source_id = d.id and g.tenant_id = #{authorizationTenantId}))
              and (#{search} = '' or position(#{search} in d.data_source_code) > 0)
            order by d.data_source_code, r.created_at desc, r.id desc limit #{limit} offset #{offset}
            """)
    @ConstructorArgs({
            @Arg(column = "config_revision_id", javaType = Long.class),
            @Arg(column = "data_source_version_id", javaType = Long.class),
            @Arg(column = "data_source_code", javaType = String.class)
    })
    java.util.List<io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.Candidate> selectBindingCandidates(
            @Param("appId") Long appId, @Param("ownerScope") String ownerScope, @Param("ownerTenantId") Long ownerTenantId,
            @Param("authorizationTenantId") Long authorizationTenantId,
            @Param("offset") int offset, @Param("limit") int limit, @Param("search") String search);

    @Insert("""
            insert into exchange_data_source_config_revision (
                id, app_id, data_source_id, data_source_version_id, data_source_version_digest,
                metadata_scope, tenant_id, current_reference, connection_snapshot,
                configuration_identity_digest, secret_ciphertext, secret_iv, secret_key_version,
                created_by, created_at, revoked_at, legacy_import_reference
            ) values (
                #{id}, #{appId}, #{dataSourceId}, #{dataSourceVersionId}, #{dataSourceVersionDigest},
                #{metadataScope}, #{tenantId}, #{currentReference},
                #{connectionSnapshotJson,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{configurationIdentityDigest}, #{secretCiphertext}, #{secretIv}, #{secretKeyVersion},
                #{createdBy}, #{createdAt}, #{revokedAt}, #{legacyImportReference}
            )
            """)
    int insert(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("dataSourceVersionId") Long dataSourceVersionId,
            @Param("dataSourceVersionDigest") String dataSourceVersionDigest,
            @Param("metadataScope") String metadataScope,
            @Param("tenantId") Long tenantId,
            @Param("currentReference") boolean currentReference,
            @Param("connectionSnapshotJson") String connectionSnapshotJson,
            @Param("configurationIdentityDigest") String configurationIdentityDigest,
            @Param("secretCiphertext") String secretCiphertext,
            @Param("secretIv") String secretIv,
            @Param("secretKeyVersion") String secretKeyVersion,
            @Param("createdBy") Long createdBy,
            @Param("createdAt") Instant createdAt,
            @Param("revokedAt") Instant revokedAt,
            @Param("legacyImportReference") String legacyImportReference
    );

    @Select("""
            select r.id
            from exchange_data_source_config_revision r
            join exchange_data_source s on s.app_id=r.app_id and s.id=r.data_source_id
            join exchange_data_source_version v on v.data_source_id=s.id and v.id=r.data_source_version_id
            where r.app_id=#{appId} and r.id=#{revisionId}
              and ((s.metadata_scope='TENANT' and s.tenant_id=#{operationTenantId}) or
                   (s.metadata_scope='APP' and exists(select 1 from exchange_data_source_tenant_grant g
                        where g.data_source_id=s.id and g.tenant_id=#{operationTenantId})))
            for update of r,v,s
            """)
    Long lockRevision(@Param("appId") Long appId,@Param("operationTenantId") Long operationTenantId,@Param("revisionId") Long revisionId);

    @Select("""
            select g.data_source_id
            from exchange_data_source_tenant_grant g
            join exchange_data_source s on s.id=g.data_source_id and s.app_id=#{appId}
            where g.data_source_id=#{dataSourceId} and g.tenant_id=#{operationTenantId}
            for update of g
            """)
    Long lockGrant(@Param("appId") Long appId,@Param("operationTenantId") Long operationTenantId,@Param("dataSourceId") Long dataSourceId);

    @Select("""
            select id, app_id, data_source_id, data_source_version_id,
                   data_source_version_digest, metadata_scope, tenant_id,
                   current_reference, connection_snapshot::text as connection_snapshot_json,
                   configuration_identity_digest,
                   case when #{includeLegacyMaterial} then secret_ciphertext end as secret_ciphertext,
                   case when #{includeLegacyMaterial} then secret_iv end as secret_iv,
                   case when #{includeLegacyMaterial} then secret_key_version end as secret_key_version,
                   created_by, created_at, revoked_at, legacy_import_reference
            from exchange_data_source_config_revision
            where app_id = #{appId} and id = #{revisionId}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "data_source_id", javaType = Long.class),
            @Arg(column = "data_source_version_id", javaType = Long.class),
            @Arg(column = "data_source_version_digest", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = String.class),
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "current_reference", javaType = boolean.class),
            @Arg(column = "connection_snapshot_json", javaType = String.class),
            @Arg(column = "configuration_identity_digest", javaType = String.class),
            @Arg(column = "secret_ciphertext", javaType = String.class),
            @Arg(column = "secret_iv", javaType = String.class),
            @Arg(column = "secret_key_version", javaType = String.class),
            @Arg(column = "created_by", javaType = Long.class),
            @Arg(column = "created_at", javaType = Instant.class),
            @Arg(column = "revoked_at", javaType = Instant.class),
            @Arg(column = "legacy_import_reference", javaType = String.class)
    })
    RevisionRow select(@Param("appId") Long appId, @Param("revisionId") Long revisionId,
            @Param("includeLegacyMaterial") boolean includeLegacyMaterial);

    @Update("""
            update exchange_data_source_config_revision
            set revoked_at = #{revokedAt}
            where app_id = #{appId} and id = #{revisionId} and revoked_at is null
            """)
    int revoke(
            @Param("appId") Long appId,
            @Param("revisionId") Long revisionId,
            @Param("revokedAt") Instant revokedAt
    );

    record RevisionRow(
            Long id,
            Long appId,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            String metadataScope,
            Long tenantId,
            boolean currentReference,
            String connectionSnapshotJson,
            String configurationIdentityDigest,
            String secretCiphertext,
            String secretIv,
            String secretKeyVersion,
            Long createdBy,
            Instant createdAt,
            Instant revokedAt,
            String legacyImportReference
    ) {
    }
}
