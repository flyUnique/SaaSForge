package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface MessageEventRuleMapper extends BaseMapper<MessageEventRuleEntity> {
    @org.apache.ibatis.annotations.Select("<script>select <choose><when test='ew.sqlSelect != null'>${ew.sqlSelect}</when><otherwise>*</otherwise></choose> from message_event_rule ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<MessageEventRuleEntity> selectRuntimeRows(@org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<MessageEventRuleEntity> selector);

    @org.apache.ibatis.annotations.Select("<script>select " + NotificationRuntimeContents.RULE_COLUMNS + " from message_event_rule where " + "<foreach collection='references' item='r' separator=' or '>(app_id = #{r.identity.appId} and tenant_id is not distinct from #{r.identity.tenantId,jdbcType=BIGINT} and rule_code = #{r.identity.resourceKey} and id = #{r.versionId} and version_no = cast(#{r.contentRevision} as bigint))</foreach></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<MessageEventRuleEntity> selectExactContent(@org.apache.ibatis.annotations.Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);

    String EDITABLE_FROM = """
            from message_event_rule r
            join metadata_publication_head h on h.resource_type = 'MESSAGE_EVENT_RULE' and h.resource_key = r.id::text
                and h.app_id = r.app_id and h.tenant_id is not distinct from r.tenant_id
                and h.metadata_scope = case when r.tenant_id is null then 'APP' else 'TENANT' end
            join metadata_resource_revision v on v.id = coalesce(h.draft_revision_id, h.published_revision_id)
            where r.app_id = #{appId} and r.tenant_id is not distinct from #{tenantId}
            <if test="status != null">and r.status = #{status}</if>
            <if test="keyword != null and keyword != ''">and (strpos(lower(v.snapshot_json::jsonb -&gt;&gt; 'ruleCode'), lower(#{keyword})) &gt; 0
                or strpos(lower(v.snapshot_json::jsonb -&gt;&gt; 'ruleName'), lower(#{keyword})) &gt; 0
                or strpos(lower(v.snapshot_json::jsonb -&gt; 'triggerKey' -&gt;&gt; 'code'), lower(#{keyword})) &gt; 0)</if>
            """;

    @org.apache.ibatis.annotations.Select("<script>select r.id, r.app_id, r.tenant_id, r.status, r.created_by, r.created_at, r.version_no, " +
            "coalesce(v.changed_by, r.updated_by) as updated_by, case when v.changed_by is null then r.updated_at else v.changed_at end as updated_at, " +
            "v.snapshot_json::jsonb -&gt;&gt; 'ruleCode' as rule_code, v.snapshot_json::jsonb -&gt;&gt; 'ruleName' as rule_name, " +
            "v.snapshot_json::jsonb -&gt; 'triggerKey' -&gt;&gt; 'kind' as trigger_kind, v.snapshot_json::jsonb -&gt; 'triggerKey' -&gt;&gt; 'code' as trigger_code, " +
            "v.snapshot_json::jsonb -&gt; 'triggerKey' -&gt;&gt; 'outcome' as trigger_outcome, (v.snapshot_json::jsonb -&gt; 'triggerKey' -&gt;&gt; 'schemaVersion')::integer as trigger_schema_version, " +
            "(v.snapshot_json::jsonb -&gt;&gt; 'priority')::integer as priority, v.snapshot_json::jsonb -&gt;&gt; 'conditionPayload' as condition_payload, " +
            "v.snapshot_json::jsonb -&gt;&gt; 'recipientStrategy' as recipient_strategy, v.snapshot_json::jsonb -&gt;&gt; 'templateBindings' as template_bindings, " +
            "v.snapshot_json::jsonb -&gt;&gt; 'contextEnrichments' as context_enrichments, v.snapshot_json::jsonb -&gt;&gt; 'throttlePolicy' as throttle_policy, " +
            "v.snapshot_json::jsonb -&gt;&gt; 'idempotencyPolicy' as idempotency_policy, v.snapshot_json::jsonb -&gt;&gt; 'bizType' as biz_type, v.snapshot_json::jsonb -&gt;&gt; 'bizId' as biz_id, v.snapshot_json::jsonb -&gt;&gt; 'mqBindingCode' as mq_binding_code " +
            EDITABLE_FROM + " order by updated_at desc, r.id desc limit #{limit} offset #{offset}</script>")
    java.util.List<MessageEventRuleEntity> pageEditable(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("tenantId") Long tenantId, @org.apache.ibatis.annotations.Param("keyword") String keyword,
            @org.apache.ibatis.annotations.Param("status") String status, @org.apache.ibatis.annotations.Param("offset") long offset,
            @org.apache.ibatis.annotations.Param("limit") int limit);

    @org.apache.ibatis.annotations.Select("<script>select count(*) " + EDITABLE_FROM + "</script>")
    long countEditable(@org.apache.ibatis.annotations.Param("appId") Long appId, @org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("keyword") String keyword, @org.apache.ibatis.annotations.Param("status") String status);

    @org.apache.ibatis.annotations.Select("""
            select exists(select 1 from message_event_rule r
                join metadata_publication_head h on h.resource_type='MESSAGE_EVENT_RULE' and h.resource_key=r.id::text
                    and h.app_id=r.app_id and h.tenant_id is not distinct from r.tenant_id
                    and h.metadata_scope=case when r.tenant_id is null then 'APP' else 'TENANT' end
                join metadata_resource_revision v on v.id=h.published_revision_id and v.resource_type=h.resource_type
                    and v.resource_key=h.resource_key and v.metadata_scope=h.metadata_scope and v.app_id=h.app_id
                    and v.tenant_id is not distinct from h.tenant_id
                where r.id=#{ruleId} and r.app_id=#{appId} and r.tenant_id is not distinct from #{tenantId}
                    and v.id=#{publishedRevisionId} and r.status=#{status} and r.version_no=#{version} and r.updated_by=#{actor})
            """)
    boolean isPublishedStatusTarget(@org.apache.ibatis.annotations.Param("ruleId") Long ruleId,
            @org.apache.ibatis.annotations.Param("appId") Long appId, @org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("publishedRevisionId") Long publishedRevisionId,
            @org.apache.ibatis.annotations.Param("status") String status, @org.apache.ibatis.annotations.Param("version") long version,
            @org.apache.ibatis.annotations.Param("actor") Long actor);
}
