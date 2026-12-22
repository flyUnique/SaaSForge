package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository.Publication;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IamInitializationPublicationMapper {
    @Insert("""
            insert into sys_tenant_app_initialization_publication
                (app_id, template_id, version_id, snapshot_json, digest, actor_type, actor_id, published_at)
            values (#{p.appId}, #{p.templateId}, #{p.versionId}, cast(#{p.snapshotJson} as jsonb), #{p.digest},
                #{p.actorType}, #{p.actorId}, #{p.publishedAt})
            """)
    int insert(@Param("p") Publication publication);

    @Select("""
            select app_id, template_id, version_id, snapshot_json::text as snapshot_json, digest,
                actor_type, actor_id, published_at
            from sys_tenant_app_initialization_publication
            where app_id=#{appId} and template_id=#{templateId} and version_id=#{versionId}
            """)
    Publication find(@Param("appId") Long appId, @Param("templateId") Long templateId, @Param("versionId") Long versionId);
}
