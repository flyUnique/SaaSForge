package io.saasforge.metadatarelease.adapter.publication.mybatis;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface MetadataPublicationHeadMapper {
    String COLUMNS = "id, metadata_scope, app_id, tenant_id, resource_type, resource_key, draft_revision_id, published_revision_id, version_no";
    String NAMESPACE = "metadata_scope = #{identity.scope} and app_id is not distinct from #{identity.appId,jdbcType=BIGINT} "
            + "and tenant_id is not distinct from #{identity.tenantId,jdbcType=BIGINT} and resource_type = #{identity.resourceType}";
    String HEAD_IDENTITY = "id = #{head.id} and metadata_scope = #{head.identity.scope} "
            + "and app_id is not distinct from #{head.identity.appId,jdbcType=BIGINT} "
            + "and tenant_id is not distinct from #{head.identity.tenantId,jdbcType=BIGINT} "
            + "and resource_type = #{head.identity.resourceType} and resource_key = #{head.identity.resourceKey}";

    @Select("select " + COLUMNS + " from metadata_publication_head where " + NAMESPACE + " and resource_key = #{identity.resourceKey}")
    MetadataPublicationHeadEntity find(@Param("identity") MetadataIdentity identity);

    @Select("select " + COLUMNS + " from metadata_publication_head where " + NAMESPACE + " and resource_key = #{identity.resourceKey} for update")
    MetadataPublicationHeadEntity lock(@Param("identity") MetadataIdentity identity);

    @Select("select exists(select 1 from metadata_publication_head where " + NAMESPACE
            + " and resource_key=#{identity.resourceKey} and (published_revision_id=#{revisionId}"
            + " or exists(select 1 from metadata_publication_action a where a.head_id=metadata_publication_head.id and a.metadata_revision_id=#{revisionId})"
            + " or exists(select 1 from metadata_installation_selection_action a where a.head_id=metadata_publication_head.id"
            + " and a.action='INSTALL' and a.selected_revision_id=#{revisionId})))")
    boolean wasPublished(@Param("identity") MetadataIdentity identity, @Param("revisionId") Long revisionId);

    @Select("<script>select " + COLUMNS + " from metadata_publication_head where " + NAMESPACE
            + " and resource_key in <foreach collection='keys' item='key' open='(' separator=',' close=')'>#{key}</foreach> order by resource_key</script>")
    List<MetadataPublicationHeadEntity> findAll(@Param("identity") MetadataIdentity identity, @Param("keys") List<String> keys);

    @Select("select " + COLUMNS + " from metadata_publication_head where " + NAMESPACE + " order by resource_key limit #{limit} offset #{offset}")
    List<MetadataPublicationHeadEntity> list(@Param("identity") MetadataIdentity identity, @Param("offset") int offset, @Param("limit") int limit);

    @Insert("""
            insert into metadata_publication_head(id, metadata_scope, app_id, tenant_id, resource_type, resource_key,
                draft_revision_id, published_revision_id, version_no)
            values (#{head.id}, #{head.identity.scope}, #{head.identity.appId}, #{head.identity.tenantId},
                #{head.identity.resourceType}, #{head.identity.resourceKey}, #{head.draftRevisionId}, null, #{head.versionNo})
            on conflict do nothing
            """)
    int insertDraft(@Param("head") MetadataPublicationHead head);

    @Update("update metadata_publication_head set draft_revision_id=#{head.draftRevisionId}, version_no=#{head.versionNo} where "
            + HEAD_IDENTITY + " and version_no=#{expected} and published_revision_id is not distinct from #{head.publishedRevisionId,jdbcType=BIGINT}")
    int stage(@Param("head") MetadataPublicationHead head, @Param("expected") long expectedVersion);

    @Update("update metadata_publication_head set draft_revision_id=null, published_revision_id=#{revisionId}, version_no=#{head.versionNo} where "
            + HEAD_IDENTITY + " and version_no=#{expected} and draft_revision_id=#{revisionId}")
    int publish(@Param("head") MetadataPublicationHead head, @Param("revisionId") Long revisionId, @Param("expected") long expectedVersion);

    @Insert("""
            insert into metadata_publication_action(id, head_id, metadata_revision_id, published_by, published_at, publication_version)
            values (#{id}, #{head.id}, #{revisionId}, #{actorId}, #{at}, #{head.versionNo})
            """)
    int appendAction(@Param("id") Long id, @Param("head") MetadataPublicationHead head, @Param("revisionId") Long revisionId,
            @Param("actorId") Long actorId, @Param("at") Instant at);

    @Insert("""
            insert into metadata_publication_head(id, metadata_scope, app_id, tenant_id, resource_type, resource_key,
                draft_revision_id, published_revision_id, version_no)
            values (#{head.id}, #{head.identity.scope}, #{head.identity.appId}, #{head.identity.tenantId},
                #{head.identity.resourceType}, #{head.identity.resourceKey}, null, #{head.publishedRevisionId}, #{head.versionNo})
            on conflict do nothing
            """)
    int insertSelection(@Param("head") MetadataPublicationHead head);

    @Update("update metadata_publication_head set published_revision_id=#{head.publishedRevisionId,jdbcType=BIGINT}, version_no=#{head.versionNo} where "
            + HEAD_IDENTITY + " and version_no=#{before.versionNo}"
            + " and draft_revision_id is not distinct from #{before.draftRevisionId,jdbcType=BIGINT}"
            + " and published_revision_id is not distinct from #{before.publishedRevisionId,jdbcType=BIGINT}")
    int selectInstallation(@Param("head") MetadataPublicationHead head, @Param("before") MetadataPublicationHead before);

    @Select("""
            select exists(select 1 from metadata_installation_selection_action
                where head_id=#{selection.headId} and publication_version=#{selection.before.versionNo} and action='INSTALL'
                    and installation_id=#{selection.preparation.installationId} and plan_revision=#{selection.preparation.planRevision}
                    and material_digest=#{selection.preparation.materialDigest}
                    and selected_revision_id is not distinct from #{selection.before.publishedRevisionId,jdbcType=BIGINT}
                    and previous_revision_id is not distinct from #{selection.selectedRevisionId,jdbcType=BIGINT})
            """)
    boolean canRestore(@Param("selection") MetadataInstallationSelection selection);

    @Insert("""
            insert into metadata_installation_selection_action(id, head_id, installation_id, plan_revision, material_digest,
                previous_revision_id, selected_revision_id, authored_draft_revision_id, publication_version, action,
                acted_by, entry_app_id, entry_tenant_id, acted_at)
            values (#{id}, #{head.id}, #{selection.preparation.installationId}, #{selection.preparation.planRevision},
                #{selection.preparation.materialDigest}, #{selection.before.publishedRevisionId,jdbcType=BIGINT},
                #{selection.selectedRevisionId,jdbcType=BIGINT}, #{head.draftRevisionId,jdbcType=BIGINT}, #{head.versionNo},
                #{selection.kind}, #{selection.actorId}, #{selection.entryAppId}, #{selection.entryTenantId}, #{selection.at})
            """)
    int appendSelectionAction(@Param("id") Long id, @Param("selection") MetadataInstallationSelection selection,
            @Param("head") MetadataPublicationHead head);
}
