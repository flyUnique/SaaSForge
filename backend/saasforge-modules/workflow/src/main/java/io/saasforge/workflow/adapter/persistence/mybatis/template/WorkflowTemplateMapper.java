package io.saasforge.workflow.adapter.persistence.mybatis.template;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface WorkflowTemplateMapper extends BaseMapper<WorkflowTemplateEntity> {
    @Select("<script>select " + WorkflowTemplateContent.DESCRIPTOR_COLUMNS + " from workflow_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    WorkflowTemplateEntity selectDescriptor(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<WorkflowTemplateEntity> selector);

    @Select("<script>select <choose><when test='ew.sqlSelect != null'>${ew.sqlSelect}</when><otherwise>*</otherwise></choose> from workflow_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<WorkflowTemplateEntity> selectRuntimeRows(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<WorkflowTemplateEntity> selector);


    @Select("select " + WorkflowTemplateContent.DESCRIPTOR_COLUMNS + " from workflow_template "
            + "where id=#{templateId} and app_id=#{appId} and (tenant_id is null or tenant_id=#{tenantId})")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    WorkflowTemplateEntity selectRuntimeDescriptor(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("templateId") Long templateId);

    @Select("select " + WorkflowTemplateContent.DESCRIPTOR_COLUMNS + " from workflow_template "
            + "where app_id=#{appId} and (tenant_id is null or tenant_id=#{tenantId}) and flow_code=#{flowCode} "
            + "and version=#{version} and status!='SEALED' "
            + "order by case when tenant_id=#{tenantId} then 1 else 0 end desc limit 1")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    WorkflowTemplateEntity selectVisibleDescriptor(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode, @Param("version") int version);

    @Select("""
            <script>
            select * from workflow_template where
            <foreach collection="references" item="ref" separator=" or ">
                (app_id=#{ref.identity.appId} and tenant_id is not distinct from #{ref.identity.tenantId}
                 and flow_code=#{ref.identity.resourceKey} and id=#{ref.versionId}
                 and version_no=cast(#{ref.contentRevision} as bigint))
            </foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<WorkflowTemplateEntity> selectExactContent(@Param("references") List<io.saasforge.metadatachange.core.MetadataContentReference> references);

    @Update("""
            <script>
            update workflow_template
            set compiled_payload=#{payload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                content_hash=#{compilation.contentHash}, updated_at=#{compilation.compiledAt},
                updated_by_type=#{compilation.actor.type}, updated_by_id=#{compilation.actor.id},
                updated_execution_reference=#{compilation.actor.executionReference},
                version_no=version_no+1
            where id=#{expected.template.id} and app_id=#{expected.template.appId} and flow_code=#{expected.template.flowCode}
              <choose><when test="expected.template.tenantId == null">and tenant_id is null</when>
                <otherwise>and tenant_id=#{expected.template.tenantId}</otherwise></choose>
              and version=#{expected.template.version} and version_no=#{expected.versionNo} and version_no &lt; 9223372036854775807
              and status='SEALED' and content_hash is null and compiled_payload='{}'::jsonb and published_at is null
            </script>
            """)
    int compileSealedExact(@Param("expected") LockedWorkflowTemplateRevision expected, @Param("payload") String payload,
            @Param("compilation") io.saasforge.workflow.core.template.WorkflowTemplateCompilationFields compilation);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select * from workflow_template
            where id = #{templateId}
              and app_id = #{appId}
              and (tenant_id is null or tenant_id = #{tenantId})
            """)
    WorkflowTemplateEntity selectByIdForRuntime(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("templateId") Long templateId
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select * from workflow_template
            where app_id = #{appId}
              and (tenant_id is null or tenant_id = #{tenantId})
              and flow_code = #{flowCode}
              and status = 'PUBLISHED'
            order by case when tenant_id = #{tenantId} then 1 else 0 end desc, version desc
            limit 1
            for share
            """)
    WorkflowTemplateEntity selectCurrentPublishedForStart(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode
    );

    @Update("""
            <script>
            update workflow_template
            set status = 'PUBLISHED',
                compiled_payload = #{compiledPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                content_hash = #{publication.contentHash},
                published_at = #{publication.publishedAt},
                published_by = #{publication.publishedBy},
                updated_at = #{publication.publishedAt},
                updated_by_type = #{publication.actor.type}, updated_by_id = #{publication.actor.id},
                updated_execution_reference = #{publication.actor.executionReference},
                version_no = version_no + 1
            where id = #{expected.template.id}
              and app_id = #{expected.template.appId}
              <choose>
                <when test="expected.template.tenantId == null">and tenant_id is null</when>
                <otherwise>and tenant_id = #{expected.template.tenantId}</otherwise>
              </choose>
              and flow_code = #{expected.template.flowCode}
              and version = #{expected.template.version}
              and status = #{expected.template.status}
              and version_no = #{expected.versionNo}
              and version_no &lt; 9223372036854775807
            </script>
            """)
    int publishExact(
            @Param("expected") LockedWorkflowTemplateRevision expected,
            @Param("compiledPayload") String compiledPayload,
            @Param("publication") WorkflowTemplatePublicationFields publication
    );

    @Update("""
            <script>
            update workflow_template
            set status = 'ARCHIVED', updated_at = #{modification.updatedAt},
                updated_by_type = #{modification.actor.type}, updated_by_id = #{modification.actor.id},
                updated_execution_reference = #{modification.actor.executionReference},
                version_no = version_no + 1
            where id = #{expected.template.id}
              and app_id = #{expected.template.appId}
              <choose>
                <when test="expected.template.tenantId == null">and tenant_id is null</when>
                <otherwise>and tenant_id = #{expected.template.tenantId}</otherwise>
              </choose>
              and flow_code = #{expected.template.flowCode}
              and version = #{expected.template.version}
              and status = #{expected.template.status}
              and version_no = #{expected.versionNo}
              and version_no &lt; 9223372036854775807
            </script>
            """)
    int archiveExact(@Param("expected") LockedWorkflowTemplateRevision expected, @Param("modification") io.saasforge.workflow.core.template.WorkflowTemplateModification modification);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select * from workflow_template
            where app_id = #{appId}
              <choose>
                <when test="ownerTenantId == null">and tenant_id is null</when>
                <otherwise>and tenant_id = #{ownerTenantId}</otherwise>
              </choose>
              and flow_code = #{flowCode}
              and version = #{version}
            </script>
            """)
    WorkflowTemplateEntity selectExactByVersion(
            @Param("appId") Long appId,
            @Param("ownerTenantId") Long ownerTenantId,
            @Param("flowCode") String flowCode,
            @Param("version") int version
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select * from workflow_template
            where app_id = #{appId}
              <choose>
                <when test="ownerTenantId == null">and tenant_id is null</when>
                <otherwise>and tenant_id = #{ownerTenantId}</otherwise>
              </choose>
              and flow_code = #{flowCode}
              and version = #{version}
            for update
            </script>
            """)
    WorkflowTemplateEntity selectExactByVersionForUpdate(
            @Param("appId") Long appId,
            @Param("ownerTenantId") Long ownerTenantId,
            @Param("flowCode") String flowCode,
            @Param("version") int version
    );

    @Update("""
            <script>
            update workflow_template
            set flow_name = #{entity.flowName},
                flow_mode = #{entity.flowMode},
                status = #{entity.status},
                service_scope = #{entity.serviceScope},
                nodes_payload = #{entity.nodesPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                config_payload = #{entity.configPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                graph_payload = #{entity.graphPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                compiled_payload = #{entity.compiledPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                designer_payload = #{entity.designerPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                content_hash = #{entity.contentHash},
                description = #{entity.description},
                updated_at = #{entity.updatedAt},
                updated_by_type = #{entity.updatedByType}, updated_by_id = #{entity.updatedById},
                updated_execution_reference = #{entity.updatedExecutionReference},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              <if test="entity.tenantId == null">
              and tenant_id is null
              </if>
              <if test="entity.tenantId != null">
              and tenant_id = #{entity.tenantId}
              </if>
              and flow_code = #{entity.flowCode}
              and version = #{entity.version}
              and status = 'DRAFT' and version_no = #{expectedVersionNo} and version_no &lt; 9223372036854775807
            </script>
            """)
    int updateExactIdentity(@Param("entity") WorkflowTemplateEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select *
            from workflow_template
            where app_id = #{appId}
              and tenant_id = #{tenantId}
              and flow_code = #{flowCode}
              and version = #{version}
              and status != 'SEALED'
            for update
            """)
    WorkflowTemplateEntity selectByAppTenantFlowCodeAndVersionForUpdate(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode,
            @Param("version") int version
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select *
            from workflow_template
            where app_id = #{appId}
              and (tenant_id is null or tenant_id = #{tenantId})
              and flow_code = #{flowCode}
              and version = #{version}
              and status != 'SEALED'
            order by case when tenant_id = #{tenantId} then 1 else 0 end desc
            limit 1
            """)
    WorkflowTemplateEntity selectVisibleByAppTenantFlowCodeAndVersion(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode,
            @Param("version") int version
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select case when latest.tenant_id is null then 'APP' else 'TENANT' end as scope,
                   latest.flow_code as flow_code,
                   latest.flow_name as flow_name,
                   latest.flow_mode as flow_mode,
                   latest.version as latest_version,
                   latest.status as latest_status,
                   published.version as published_version,
                   published.published_at as published_at,
                   latest.updated_at as updated_at
            from workflow_template latest
            left join workflow_template published
              on published.id = (
                    select candidate.id
                    from workflow_template candidate
                    where candidate.app_id = #{appId}
                      and candidate.tenant_id is not distinct from #{tenantId}
                      and candidate.flow_code = latest.flow_code
                      and candidate.status = 'PUBLISHED'
                    order by candidate.version desc
                    limit 1
              )
            where latest.app_id = #{appId}
              and latest.status != 'SEALED'
              and latest.tenant_id is not distinct from #{tenantId}
              and latest.id = (
                    select candidate.id
                    from workflow_template candidate
                    where candidate.app_id = #{appId}
                      and candidate.tenant_id is not distinct from #{tenantId}
                      and candidate.flow_code = latest.flow_code
                      and candidate.status != 'SEALED'
                    order by candidate.version desc
                    limit 1
              )
              <if test="keyword != null">
              and (lower(latest.flow_code) like concat('%', lower(#{keyword}), '%')
                   or lower(latest.flow_name) like concat('%', lower(#{keyword}), '%'))
              </if>
              <if test="flowMode != null">
              and latest.flow_mode = #{flowMode}
              </if>
              <if test="status != null">
              and latest.status = #{status}
              </if>
            order by latest.flow_code asc
            offset #{offset}
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "scope", javaType = io.saasforge.metadata.MetadataScope.class),
            @Arg(column = "flow_code", javaType = String.class),
            @Arg(column = "flow_name", javaType = String.class),
            @Arg(column = "flow_mode", javaType = WorkflowFlowMode.class),
            @Arg(column = "latest_version", javaType = int.class),
            @Arg(column = "latest_status", javaType = WorkflowTemplateStatus.class),
            @Arg(column = "published_version", javaType = Integer.class),
            @Arg(column = "published_at", javaType = Instant.class),
            @Arg(column = "updated_at", javaType = Instant.class)
    })
    List<WorkflowTemplateCatalogItem> selectTemplateCatalog(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("flowMode") String flowMode,
            @Param("status") String status,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select count(*)
            from workflow_template latest
            where latest.app_id = #{appId}
              and latest.status != 'SEALED'
              and latest.tenant_id is not distinct from #{tenantId}
              and latest.id = (
                    select candidate.id
                    from workflow_template candidate
                    where candidate.app_id = #{appId}
                      and candidate.tenant_id is not distinct from #{tenantId}
                      and candidate.flow_code = latest.flow_code
                      and candidate.status != 'SEALED'
                    order by candidate.version desc
                    limit 1
              )
              <if test="keyword != null">
              and (lower(latest.flow_code) like concat('%', lower(#{keyword}), '%')
                   or lower(latest.flow_name) like concat('%', lower(#{keyword}), '%'))
              </if>
              <if test="flowMode != null">
              and latest.flow_mode = #{flowMode}
              </if>
              <if test="status != null">
              and latest.status = #{status}
              </if>
            </script>
            """)
    long countTemplateCatalog(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("flowMode") String flowMode,
            @Param("status") String status
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select case when visible.tenant_id is null then 'APP' else 'TENANT' end as scope,
                   flow_code,
                   version,
                   flow_mode,
                   status,
                   published_at,
                   updated_at
            from workflow_template visible
            where visible.app_id = #{appId}
              and visible.status != 'SEALED'
              and visible.tenant_id is not distinct from #{tenantId}
              and visible.flow_code = #{flowCode}
              and visible.id = (
                    select candidate.id
                    from workflow_template candidate
                    where candidate.app_id = #{appId}
                      and candidate.tenant_id is not distinct from #{tenantId}
                      and candidate.flow_code = visible.flow_code
                      and candidate.status != 'SEALED'
                      and candidate.version = visible.version
                    order by candidate.id
                    limit 1
              )
            order by visible.version desc
            """)
    @ConstructorArgs({
            @Arg(column = "scope", javaType = io.saasforge.metadata.MetadataScope.class),
            @Arg(column = "flow_code", javaType = String.class),
            @Arg(column = "version", javaType = int.class),
            @Arg(column = "flow_mode", javaType = WorkflowFlowMode.class),
            @Arg(column = "status", javaType = WorkflowTemplateStatus.class),
            @Arg(column = "published_at", javaType = Instant.class),
            @Arg(column = "updated_at", javaType = Instant.class)
    })
    List<WorkflowTemplateVersionItem> selectTemplateVersions(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("flowCode") String flowCode
    );
}
