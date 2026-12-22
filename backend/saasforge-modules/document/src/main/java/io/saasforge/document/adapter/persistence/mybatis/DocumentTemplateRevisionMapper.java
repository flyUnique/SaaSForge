package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.port.DocumentTemplateRevisionRepository.Head;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DocumentTemplateRevisionMapper {
    String HEAD = "select app_id, id as template_id, version_no as row_version_no, content_revision_no as revision_no, draft_revision_id, published_revision_id from document_template where app_id=#{appId} and id=#{templateId}";
    String COLUMNS = "r.id, r.app_id, r.template_id, r.revision_no, r.snapshot_json, r.digest, r.changed_by_type, r.changed_by, r.execution_reference, r.changed_at";

    String READ_COLUMNS = "r.id, r.app_id as appId, r.template_id as templateId, r.revision_no as revisionNo, r.digest, r.changed_by_type as changedByType, r.changed_by as changedBy, r.execution_reference as executionReference, r.changed_at as changedAt";

    String AUTHOR_HISTORY = " and (not exists (select 1 from document_template_installation_candidate c where c.app_id=r.app_id and c.template_id=r.template_id and c.revision_id=r.id) "
            + "or exists (select 1 from document_template_publication_action a where a.app_id=r.app_id and a.template_id=r.template_id and a.revision_id=r.id))";

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select(HEAD) Head head(@Param("appId") Long appId, @Param("templateId") Long templateId);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select(HEAD + " for update") Head lock(@Param("appId") Long appId, @Param("templateId") Long templateId);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select " + COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} and r.id=#{id}" + AUTHOR_HISTORY)
    DocumentTemplateRevision find(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("id") Long revisionId);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select " + COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId}" + AUTHOR_HISTORY + " order by r.revision_no desc limit #{limit} offset #{offset}")
    List<DocumentTemplateRevision> list(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("offset") int offset, @Param("limit") int limit);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select count(*) from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId}" + AUTHOR_HISTORY)
    long count(@Param("appId") Long appId, @Param("templateId") Long templateId);
    @Select("select " + COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} and r.id=#{id} "
            + "and (exists (select 1 from document_template_publication_action a where a.app_id=r.app_id and a.template_id=r.template_id and a.revision_id=r.id) "
            + "or r.initially_published)")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentTemplateRevision findPublishedRevision(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("id") Long revisionId);
    @Select("select " + COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} "
            + "and r.snapshot_json::jsonb->'template'->'source'->>'type'='FILE_ASSET' "
            + "and (r.snapshot_json::jsonb->'template'->'source'->>'fileTenantId')::bigint=#{fileOwnerTenantId} "
            + "and r.snapshot_json::jsonb->'template'->'source'->>'fileCode'=#{fileCode} "
            + "and r.snapshot_json::jsonb->'template'->>'status' in ('ACTIVE','RETIRED') "
            + "and (r.initially_published or exists (select 1 from document_template_publication_action a where a.app_id=r.app_id and a.template_id=r.template_id and a.revision_id=r.id)) "
            + "order by r.revision_no desc limit 1")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentTemplateRevision findPublishedSource(@Param("appId") Long appId, @Param("templateId") Long templateId,
            @Param("fileOwnerTenantId") Long fileOwnerTenantId, @Param("fileCode") String fileCode);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select " + COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id where t.app_id=#{appId} and t.id=#{templateId}")
    DocumentTemplateRevision published(@Param("appId") Long appId, @Param("templateId") Long templateId);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select " + COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id "
            + "where t.app_id=#{appId} and t.template_code=#{templateCode} and t.template_version=#{templateVersion}")
    DocumentTemplateRevision publishedByKey(@Param("appId") Long appId, @Param("templateCode") String templateCode, @Param("templateVersion") String templateVersion);
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select " + COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id where t.app_id=#{appId} order by t.id")
    List<DocumentTemplateRevision> listPublished(@Param("appId") Long appId);
    @Select("select " + READ_COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} and r.id=#{id}" + AUTHOR_HISTORY)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRevisionReadRow findDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("id") Long revisionId);

    @Select("select " + READ_COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId}" + AUTHOR_HISTORY + " order by r.revision_no desc limit #{limit} offset #{offset}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<DocumentRevisionReadRow> listDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("offset") int offset, @Param("limit") int limit);

    @Select("select " + READ_COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} and r.id=#{id} "
            + "and (exists (select 1 from document_template_publication_action a where a.app_id=r.app_id and a.template_id=r.template_id and a.revision_id=r.id) "
            + "or r.initially_published)")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRevisionReadRow findPublishedRevisionDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("id") Long revisionId);

    @Select("select " + READ_COLUMNS + " from document_template_revision r where r.app_id=#{appId} and r.template_id=#{templateId} "
            + "and r.snapshot_json::jsonb->'template'->'source'->>'type'='FILE_ASSET' "
            + "and (r.snapshot_json::jsonb->'template'->'source'->>'fileTenantId')::bigint=#{fileOwnerTenantId} "
            + "and r.snapshot_json::jsonb->'template'->'source'->>'fileCode'=#{fileCode} "
            + "and r.snapshot_json::jsonb->'template'->>'status' in ('ACTIVE','RETIRED') "
            + "and (r.initially_published or exists (select 1 from document_template_publication_action a where a.app_id=r.app_id and a.template_id=r.template_id and a.revision_id=r.id)) "
            + "order by r.revision_no desc limit 1")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRevisionReadRow findPublishedSourceDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId,
            @Param("fileOwnerTenantId") Long fileOwnerTenantId, @Param("fileCode") String fileCode);

    @Select("select " + READ_COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id where t.app_id=#{appId} and t.id=#{templateId}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRevisionReadRow publishedDescriptor(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Select("select " + READ_COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id "
            + "where t.app_id=#{appId} and t.template_code=#{templateCode} and t.template_version=#{templateVersion}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    DocumentRevisionReadRow publishedByKeyDescriptor(@Param("appId") Long appId, @Param("templateCode") String templateCode, @Param("templateVersion") String templateVersion);

    @Select("select " + READ_COLUMNS + " from document_template t join document_template_revision r on r.app_id=t.app_id and r.template_id=t.id and r.id=t.published_revision_id where t.app_id=#{appId} order by t.id")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<DocumentRevisionReadRow> listPublishedDescriptor(@Param("appId") Long appId);

    @Select("""
            <script>
            select r.id, r.app_id as appId, r.template_id as templateId, r.revision_no as revisionNo, r.snapshot_json as snapshotJson, r.digest,
                   r.changed_by_type as changedByType, r.changed_by as changedBy, r.execution_reference as executionReference, r.changed_at as changedAt
            from document_template_revision r where
            <foreach collection="references" item="ref" separator=" or ">
                (r.app_id=#{ref.identity.appId} and r.template_id=cast(#{ref.identity.resourceKey} as bigint)
                 and r.id=#{ref.versionId} and r.digest=#{ref.contentRevision})
            </foreach>
            </script>
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<DocumentRevisionReadRow> exactContent(@Param("references") List<io.saasforge.metadatachange.core.MetadataContentReference> references);

    @Insert("""
            insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,
                changed_by_type,changed_by,execution_reference,changed_at)
            values (#{r.id},#{r.appId},#{r.templateId},#{r.revisionNo},#{r.snapshotJson},#{r.digest},
                #{r.changedByType},#{r.changedBy},#{r.executionReference},#{r.changedAt})
            """)
    int insert(@Param("r") DocumentTemplateRevision revision);
    @Update("""
            update document_template set draft_revision_id=#{r.id}, content_revision_no=#{r.revisionNo},
                version_no=version_no+1, updated_at=#{r.changedAt}, updated_by_type='SYS_USER', updated_by_id=#{r.changedBy},
                updated_execution_reference=#{r.executionReference}
            where app_id=#{r.appId} and id=#{r.templateId} and version_no=#{expected}
                and content_revision_no=#{r.revisionNo}-1
            """)
    int advance(@Param("r") DocumentTemplateRevision revision, @Param("expected") long expected);
    @Update("""
            update document_template set published_revision_id=#{revisionId}, draft_revision_id=null,
                version_no=version_no+1, updated_at=#{at}, updated_by_type='SYS_USER', updated_by_id=#{actorId},
                updated_execution_reference=null
            where app_id=#{appId} and id=#{templateId} and draft_revision_id=#{revisionId} and version_no=#{expected}
            """)
    int publish(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("revisionId") Long revisionId,
            @Param("expected") long expected, @Param("actorId") Long actorId, @Param("at") Instant at);
    @Insert("""
            insert into document_template_publication_action(id,app_id,template_id,revision_id,published_by,published_at)
            values (#{id},#{appId},#{templateId},#{revisionId},#{actorId},#{at})
            """)
    int appendAction(@Param("id") Long id, @Param("appId") Long appId, @Param("templateId") Long templateId,
            @Param("revisionId") Long revisionId, @Param("actorId") Long actorId, @Param("at") Instant at);
}
