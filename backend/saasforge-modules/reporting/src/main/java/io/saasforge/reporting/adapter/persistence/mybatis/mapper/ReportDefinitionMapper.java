package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportDefinitionEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ReportDefinitionMapper {

    @Update("""
            update report_definition set current_draft_version_id = #{entity.currentDraftVersionId},
                current_published_version_id = #{entity.currentPublishedVersionId}, enabled = #{entity.enabled},
                name = #{entity.name}, description = #{entity.description},
                archived_at = #{entity.archivedAt}, updated_by = #{entity.updatedBy},
                updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
              and updated_at <= #{entity.updatedAt}
            """)
    int updateNativeHead(@Param("entity") ReportDefinitionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Insert("""
            insert into report_definition (id, app_id, code, name, description, enabled, current_draft_version_id,
                current_published_version_id, created_by, updated_by, created_at, updated_at, archived_at, version_no)
            values (#{id}, #{appId}, #{code}, #{name}, #{description}, #{enabled}, #{currentDraftVersionId},
                #{currentPublishedVersionId}, #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt}, #{archivedAt}, #{versionNo})
            """)
    int insert(ReportDefinitionEntity entity);

    @Select("""
            select id, app_id as appId, code, name, description, enabled,
                current_draft_version_id as currentDraftVersionId,
                current_published_version_id as currentPublishedVersionId,
                created_by as createdBy, updated_by as updatedBy, version_no as versionNo,
                created_at as createdAt, updated_at as updatedAt, archived_at as archivedAt
            from report_definition where app_id = #{appId} and id = #{id}
            """)
    ReportDefinitionEntity findById(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            select id, app_id as appId, code, name, description, enabled,
                current_draft_version_id as currentDraftVersionId,
                current_published_version_id as currentPublishedVersionId,
                created_by as createdBy, updated_by as updatedBy, version_no as versionNo,
                created_at as createdAt, updated_at as updatedAt, archived_at as archivedAt
            from report_definition where app_id = #{appId} and code = #{code}
            """)
    ReportDefinitionEntity findByCode(@Param("appId") Long appId, @Param("code") String code);

    @Select("""
            select id, app_id as appId, code, name, description, enabled,
                current_draft_version_id as currentDraftVersionId,
                current_published_version_id as currentPublishedVersionId,
                created_by as createdBy, updated_by as updatedBy, version_no as versionNo,
                created_at as createdAt, updated_at as updatedAt, archived_at as archivedAt
            from report_definition where app_id = #{appId} and code = #{code} for update
            """)
    ReportDefinitionEntity findByCodeForUpdate(
            @Param("appId") Long appId,
            @Param("code") String code
    );

    @Select("""
            select id, app_id as appId, code, name, description, enabled,
                current_draft_version_id as currentDraftVersionId,
                current_published_version_id as currentPublishedVersionId,
                created_by as createdBy, updated_by as updatedBy, version_no as versionNo,
                created_at as createdAt, updated_at as updatedAt, archived_at as archivedAt
            from report_definition where app_id = #{appId} and id = #{id} for update
            """)
    ReportDefinitionEntity findByIdForUpdate(@Param("appId") Long appId, @Param("id") Long id);

    @Select("""
            <script>
            select id, app_id as appId, code, name, description, enabled,
                current_draft_version_id as currentDraftVersionId,
                current_published_version_id as currentPublishedVersionId,
                created_by as createdBy, updated_by as updatedBy, version_no as versionNo,
                created_at as createdAt, updated_at as updatedAt, archived_at as archivedAt
            from report_definition where app_id = #{appId}
            <if test="keyword != null"> and (lower(code) like #{keyword} escape '\\' or lower(name) like #{keyword} escape '\\') </if>
            <if test="enabled != null"> and enabled = #{enabled} </if>
            order by updated_at desc, id desc limit #{limit} offset #{offset}
            </script>
            """)
    List<ReportDefinitionEntity> page(@Param("appId") Long appId, @Param("keyword") String keyword,
                                      @Param("enabled") Boolean enabled, @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            <script>
            select count(*) from report_definition where app_id = #{appId}
            <if test="keyword != null"> and (lower(code) like #{keyword} escape '\\' or lower(name) like #{keyword} escape '\\') </if>
            <if test="enabled != null"> and enabled = #{enabled} </if>
            </script>
            """)
    long count(@Param("appId") Long appId, @Param("keyword") String keyword, @Param("enabled") Boolean enabled);

    @Update("""
            update report_definition set name = #{entity.name}, description = #{entity.description}, enabled = #{entity.enabled},
                updated_by = #{entity.updatedBy}, updated_at = #{entity.updatedAt}, archived_at = #{entity.archivedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateMetadata(ReportDefinitionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Update("""
            update report_definition set current_draft_version_id = #{entity.currentDraftVersionId},
                current_published_version_id = #{entity.currentPublishedVersionId}, updated_by = #{entity.updatedBy},
                updated_at = #{entity.updatedAt}, version_no = version_no + 1
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateVersionPointers(ReportDefinitionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);
}
