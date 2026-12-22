package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionDependencyEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ReportVersionDependencyMapper {

    @Select("""
            select distinct r.id as definitionId, v.id as versionId, r.code
            from report_version_dependency d
            join report_version v on v.app_id = d.app_id and v.id = d.report_version_id and v.status = 'PUBLISHED'
            join report_definition r on r.app_id = v.app_id and r.id = v.report_definition_id
                and r.current_published_version_id = v.id
            where d.app_id = #{appId} and d.dependency_type = #{resourceType} and d.dependency_resource_id = #{versionId}
            order by r.id, v.id limit #{limit}
            """)
    List<io.saasforge.reporting.application.port.ReportVersionDependencyRepository.Consumer> findPublishedConsumers(
            @Param("appId") Long appId, @Param("resourceType") String resourceType,
            @Param("versionId") Long versionId, @Param("limit") int limit);

    @Insert("""
            insert into report_version_dependency (id, app_id, report_version_id, dependency_type, dependency_resource_id,
                dependency_version_id, dependency_key, dependency_contract_version, dependency_digest, created_at)
            select #{entity.id}, #{entity.appId}, #{entity.reportVersionId}, #{entity.dependencyType},
                #{entity.dependencyResourceId}, #{entity.dependencyVersionId}, #{entity.dependencyKey},
                #{entity.dependencyContractVersion}, #{entity.dependencyDigest}, #{entity.createdAt}
            from report_version
            where app_id = #{appId} and id = #{versionId} and version_no = #{expectedVersionNo} and status = 'PUBLISHED'
            """)
    int insertForPublishedVersion(@Param("entity") ReportVersionDependencyEntity entity, @Param("appId") Long appId,
                                  @Param("versionId") Long versionId, @Param("expectedVersionNo") long expectedVersionNo);

    @Insert("""
            insert into report_version_dependency (id, app_id, report_version_id, dependency_type, dependency_resource_id,
                dependency_version_id, dependency_key, dependency_contract_version, dependency_digest, created_at)
            select #{entity.id}, #{entity.appId}, #{entity.reportVersionId}, #{entity.dependencyType},
                #{entity.dependencyResourceId}, #{entity.dependencyVersionId}, #{entity.dependencyKey},
                #{entity.dependencyContractVersion}, #{entity.dependencyDigest}, #{entity.createdAt}
            from report_version
            where app_id = #{entity.appId} and id = #{entity.reportVersionId} and status = 'SEALED'
            """)
    int insertForSealedVersion(@Param("entity") ReportVersionDependencyEntity entity);

    @Select("""
            select id, app_id as appId, report_version_id as reportVersionId, dependency_type as dependencyType,
                dependency_resource_id as dependencyResourceId, dependency_version_id as dependencyVersionId,
                dependency_key as dependencyKey, dependency_contract_version as dependencyContractVersion,
                dependency_digest as dependencyDigest, created_at as createdAt
            from report_version_dependency where app_id = #{appId} and report_version_id = #{versionId}
            order by dependency_type asc, dependency_resource_id asc nulls last, dependency_version_id asc nulls last,
                dependency_key asc nulls last, dependency_contract_version asc nulls last, id asc
            """)
    List<ReportVersionDependencyEntity> findByVersion(@Param("appId") Long appId, @Param("versionId") Long versionId);
}
