package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Kind;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Target;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Visibility;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * One PostgreSQL statement per preview or evidence capture. No MP paging interceptor:
 * reverse traversal, authorization, totals and the page must share a statement snapshot.
 */
@Mapper
public interface AgentSkillImpactMapper {
    // UNION deduplicates each level of a diamond. Saturating the distance guarantees a fixed point even
    // for a corrupt cycle without cutting off any downstream blocker. Legal skill paths have <= 64 nodes.
    String GRAPH = """
            with recursive root as (
                select r.app_id, r.tenant_id, r.definition_id, r.id, r.status, r.version_no
                from agent_skill_release r
                join agent_skill_definition d on d.id = r.definition_id and d.app_id = r.app_id
                    and d.tenant_id is not distinct from r.tenant_id
                where r.app_id = #{target.owner.appId} and r.tenant_id is not distinct from #{target.owner.tenantId,jdbcType=BIGINT}
                    and r.definition_id = #{target.definitionId} and r.id = #{target.releaseId}
            ), walk(app_id, tenant_id, id, depth) as (
                select app_id, tenant_id, id, 0 from root
                union
                select r.app_id, r.tenant_id, r.id, least(w.depth + 1, """ + AgentSkillDependencyTraversal.MAX_DEPTH + """
                )
                from walk w
                join agent_skill_release_skill b on b.app_id = w.app_id and b.dependency_release_id = w.id
                    and (w.tenant_id is null or b.tenant_id = w.tenant_id)
                join agent_skill_release r on r.id = b.skill_release_id and r.app_id = b.app_id
                    and r.tenant_id is not distinct from b.tenant_id
            ), skills as (
                select app_id, tenant_id, id, min(depth) as depth from walk group by app_id, tenant_id, id
            ), agents as (
                select r.app_id, r.tenant_id, r.definition_id, r.id, r.status, d.agent_code, min(s.depth) + 1 as depth
                from skills s
                join agent_release_skill b on b.app_id = s.app_id and b.skill_release_id = s.id
                    and (s.tenant_id is null or b.tenant_id = s.tenant_id)
                join agent_release r on r.app_id = b.app_id and r.id = b.agent_release_id
                    and r.tenant_id is not distinct from b.tenant_id
                left join agent_definition d on d.id = r.definition_id and d.app_id = r.app_id
                    and d.tenant_id is not distinct from r.tenant_id
                group by r.app_id, r.tenant_id, r.definition_id, r.id, r.status, d.agent_code
            ), runs as (
                select r.source_app_id, r.tenant_id, r.id, r.status, r.execution_purpose, a.depth + 1 as depth,
                       r.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED') as pending,
                       t.created_by_type, t.created_by_id
                from agents a
                join agent_run r on r.source_app_id = a.app_id and r.agent_release_id = a.id
                    and (a.tenant_id is null or a.tenant_id = r.tenant_id)
                left join agent_thread t on t.source_app_id = r.source_app_id and t.tenant_id = r.tenant_id
                    and t.id = r.thread_id and t.agent_release_id = r.agent_release_id
            ), session_sources as (
                select s.source_app_id, s.tenant_id, s.id, a.depth + 1 as depth
                from agents a
                join agent_scope_source_dependency dep on dep.source_app_id = a.app_id
                    and dep.source_kind = 'AGENT_RELEASE' and dep.source_id = a.id
                    and (a.tenant_id is null or dep.tenant_id = a.tenant_id)
                join agent_scope_session s on s.source_app_id = dep.source_app_id and s.tenant_id = dep.tenant_id
                    and s.id = dep.session_id and s.agent_release_id = a.id
                union all
                select dep.source_app_id, dep.tenant_id, dep.session_id, k.depth + 1
                from skills k
                join agent_scope_source_dependency dep on dep.source_app_id = k.app_id
                    and dep.source_kind = 'SKILL' and dep.source_id = k.id
                    and (k.tenant_id is null or dep.tenant_id = k.tenant_id)
            ), installation_targets as (
                select 'AGENT_SKILL_RELEASE' as kind, s.app_id, s.tenant_id, s.id, r.definition_id, s.depth
                from skills s join agent_skill_release r on r.id = s.id and r.app_id = s.app_id
                    and r.tenant_id is not distinct from s.tenant_id
                union all
                select 'AGENT_RELEASE', app_id, tenant_id, id, definition_id, depth from agents
            ), impacts(kind, tenant_id, code, id, status, depth, blocking, in_flight, actor_type, actor_id,
                       operation_tenant_id, installation_kind, action_id) as (
                select 'AGENT_SKILL_RELEASE', s.tenant_id, d.skill_code, s.id, r.status, s.depth,
                       r.status = 'ACTIVE', false, null::varchar, null::bigint, null::bigint, null::varchar, null::bigint
                from skills s
                join agent_skill_release r on r.id = s.id and r.app_id = s.app_id and r.tenant_id is not distinct from s.tenant_id
                left join agent_skill_definition d on d.id = r.definition_id and d.app_id = r.app_id
                    and d.tenant_id is not distinct from r.tenant_id
                where s.depth > 0
                union all
                select 'AGENT_RELEASE', tenant_id, agent_code, id, status, depth, status = 'ACTIVE', false,
                       null, null, null, null, null from agents
                union all
                select 'AGENT_ALIAS', x.tenant_id, x.alias_code, x.id, x.status, a.depth + 1,
                       x.status = 'ACTIVE', false, null, null, null, null, null
                from agents a
                join agent_alias x on x.app_id = a.app_id and x.tenant_id is not distinct from a.tenant_id
                    and x.definition_id = a.definition_id and x.release_id = a.id
                union all
                select 'AGENT_DRAFT', r.tenant_id, d.agent_code, r.id, 'DRAFT', min(s.depth) + 1,
                       false, false, null, null, null, null, null
                from skills s
                join agent_draft_skill b on b.app_id = s.app_id and b.skill_release_id = s.id
                    and (s.tenant_id is null or b.tenant_id = s.tenant_id)
                join agent_draft r on r.id = b.draft_id and r.app_id = b.app_id and r.tenant_id is not distinct from b.tenant_id
                join agent_definition d on d.id = r.definition_id and d.app_id = r.app_id
                    and d.tenant_id is not distinct from r.tenant_id
                group by r.tenant_id, d.agent_code, r.id
                union all
                select 'AGENT_POLICY', p.tenant_id, p.policy_code, p.id, p.status, a.depth + 1,
                       true, false, null, null, null, null, null
                from agents a
                join agent_policy p on p.app_id = a.app_id and p.scope_ref_id = a.id
                    and p.tenant_id is not distinct from a.tenant_id
                    and p.policy_scope = 'AGENT_RELEASE' and p.status = 'ACTIVE'
                union all
                select 'AGENT_RUN', tenant_id, execution_purpose, id, status, depth, pending, pending,
                       created_by_type, created_by_id, null, null, null from runs
                union all
                select 'AGENT_APPROVAL', p.tenant_id, 'APPROVAL', p.id, p.status, r.depth + 1,
                       r.pending and p.status in ('PENDING','APPROVED'), r.pending and p.status in ('PENDING','APPROVED'),
                       r.created_by_type, r.created_by_id, null, null, null
                from runs r
                join agent_approval p on p.source_app_id = r.source_app_id and p.tenant_id = r.tenant_id and p.run_id = r.id
                union all
                select 'AGENT_TOOL_CALL', c.tenant_id, 'TOOL_CALL', c.id, c.status, r.depth + 1,
                       r.pending and c.status in ('PROPOSED','WAITING_APPROVAL','APPROVED','EXECUTING'),
                       r.pending and c.status in ('PROPOSED','WAITING_APPROVAL','APPROVED','EXECUTING'),
                       r.created_by_type, r.created_by_id, null, null, null
                from runs r
                join agent_tool_call c on c.source_app_id = r.source_app_id and c.tenant_id = r.tenant_id and c.run_id = r.id
                union all
                select 'AGENT_SESSION', s.tenant_id, 'SESSION', s.id,
                       case when s.invalidated_at is not null then 'INVALIDATED'
                            when s.execution_blocked_at is not null then 'BLOCKED' else 'ACTIVE' end,
                       min(dep.depth), s.invalidated_at is null and r.id is not null,
                       s.invalidated_at is null and r.id is not null,
                       s.requested_by_type, s.requested_by_id, null, null, null
                from session_sources dep
                join agent_scope_session s on s.id = dep.id and s.tenant_id = dep.tenant_id
                    and s.source_app_id = dep.source_app_id
                left join agent_run r on r.id = s.active_run_id and r.tenant_id = s.tenant_id
                    and r.source_app_id = s.source_app_id and r.agent_release_id = s.agent_release_id
                    and r.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED')
                group by s.id, r.id
                union all
                select 'METADATA_INSTALLATION', p.tenant_id, p.resource_code, p.installation_id, 'CURRENT', t.depth + 1,
                       true, false, null, null, i.operation_tenant_id, p.resource_type, p.installation_action_id
                from installation_targets t
                join agent_metadata_installation_publication p on p.resource_type = t.kind and p.app_id = t.app_id
                    and p.tenant_id is not distinct from t.tenant_id and p.parent_id = t.definition_id
                    and p.previous_selected_version_id = t.id and p.disposition = 'CURRENT'
                join agent_metadata_publication_selection s on s.resource_type = p.resource_type and s.app_id = p.app_id
                    and s.tenant_id is not distinct from p.tenant_id and s.resource_code = p.resource_code
                    and s.parent_id = p.parent_id and s.selected_version_id = p.native_version_id
                left join metadata_native_installation_action i on i.id = p.installation_action_id and i.action = 'INSTALL'
                    and i.entry_app_id = p.app_id and i.owner_app_id = p.app_id
                    and i.owner_tenant_id is not distinct from p.tenant_id and i.installation_id = p.installation_id
                    and i.resource_type = p.resource_type and i.native_version_id = p.native_version_id
            )
            """;

    String ORDER = "depth, kind, tenant_id nulls first, id, action_id ";

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(GRAPH + """
            , classified as (
                select kind, tenant_id, code, id, status, depth, action_id, in_flight,
                    (blocking or #{target.abandonment}) as disallows,
                    ((tenant_id is null or tenant_id = #{access.tenantId}) and code is not null and
                        case kind
                            when 'AGENT_SKILL_RELEASE' then true
                            when 'AGENT_RELEASE' then #{access.definitions}
                            when 'AGENT_ALIAS' then #{access.definitions}
                            when 'AGENT_DRAFT' then #{access.definitions}
                            when 'AGENT_POLICY' then #{access.policies}
                            when 'METADATA_INSTALLATION' then #{access.installations}
                                and operation_tenant_id = #{access.tenantId}
                                and (installation_kind = 'AGENT_SKILL_RELEASE' or #{access.definitions})
                            else kind in ('AGENT_RUN', 'AGENT_SESSION', 'AGENT_TOOL_CALL', 'AGENT_APPROVAL')
                                and #{access.runs} and actor_type = #{access.actorType} and actor_id = #{access.actorId}
                                and (kind <> 'AGENT_APPROVAL' or #{access.approvals})
                        end) is true as visible
                from impacts i
            ), summary as (
                select count(*) filter (where visible) as total,
                       count(*) filter (where visible and disallows) as blocking_total,
                       count(*) filter (where visible and in_flight) as in_flight_total,
                       coalesce(bool_or(disallows), false) as blocked,
                       coalesce(bool_or(disallows and not visible), false) as hidden
                from classified
            ), visible_page as (
                -- A changed visibility or a removed reference can leave the requested page empty.
                select * from classified where visible and (select total from summary) > #{offset} order by
            """ + ORDER + """
                limit #{limit} offset #{offset}
            )
            select r.status as "rootStatus", r.version_no as "versionNo", s.blocked, s.hidden, s.total,
                   s.blocking_total as "blockingTotal", s.in_flight_total as "inFlightTotal",
                   v.kind, case when v.tenant_id is null then 'APP' else 'TENANT' end as scope,
                   v.code, v.id, v.status, v.depth, v.disallows as blocking, v.in_flight as "inFlight"
            from root r cross join summary s left join visible_page v on true
            order by v.depth, v.kind, v.tenant_id nulls first, v.id, v.action_id
            """)
    List<PageRow> page(@Param("target") Target target, @Param("access") Visibility access,
            @Param("offset") long offset, @Param("limit") int limit);

    record PageRow(AgentSkillReleaseStatus rootStatus, long versionNo, boolean blocked, boolean hidden, long total,
            long blockingTotal, long inFlightTotal,
            Kind kind, String scope, String code, Long id, String status, Integer depth, Boolean blocking, Boolean inFlight) {
    }

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(GRAPH + """
            , eligibility as (select exists(select 1 from impacts where blocking or #{target.abandonment}) as blocked)
            select e.blocked, case when e.blocked and not #{captureBlocked} then null else jsonb_build_object(
                    'appId', r.app_id::text, 'tenantId', r.tenant_id::text,
                    'definitionId', r.definition_id::text, 'releaseId', r.id::text,
                    'versionNo', r.version_no::text, 'status', r.status, 'blocked', e.blocked,
                    'references', coalesce((
                    select jsonb_agg(jsonb_build_object(
                        'resourceType', kind, 'metadataScope', case when tenant_id is null then 'APP' else 'TENANT' end,
                        'tenantId', tenant_id::text, 'resourceCode', code, 'versionId', id::text, 'status', status,
                        'depth', depth, 'blocking', blocking, 'inFlight', in_flight,
                        'installationActionId', action_id::text) order by
            """ + ORDER + """
                    ) from impacts
                    ), '[]'::jsonb))::text end as "impactJson"
            from root r cross join eligibility e
            """)
    EvidenceRow evidence(@Param("target") Target target, @Param("captureBlocked") boolean captureBlocked);

    record EvidenceRow(boolean blocked, String impactJson) {
    }
}
