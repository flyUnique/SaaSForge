package io.saasforge.agent.adapter.persistence.directory;

import io.saasforge.agent.core.directory.AgentLifecycle.Subject;

/**
 * PostgreSQL reverse traversal, using a single statement snapshot for both paging
 * and totals. This is not a MyBatis-Plus paged query. The version projection is
 * shared with native installation withdrawal and abandoned-version cleanup.
 */
final class AgentLifecycleImpacts {
    private AgentLifecycleImpacts() { }

    private static String query(Subject subject) {
        if (subject.versionId() != null) return VERSIONS;
        return DIRECTORY + switch (subject.target().kind()) {
            case DEFINITION -> DEFINITION + NATIVE_HISTORY;
            case CAPABILITY -> CAPABILITY + NATIVE_HISTORY;
            case ALIAS -> ALIAS;
            case MCP -> MCP;
            case SKILL -> throw new IllegalArgumentException("Use the skill lifecycle");
        } + ") links(kind,tenant_id,id,status)";
    }

    private static final String DIRECTORY = """
            select kind, tenant_id, id, status, true as direct, true as blocking, false as in_flight,
                   null::bigint as actor_id, false as via_skill, null::varchar as native_kind, null::bigint as operation_tenant
              from (
            """;

    private static final String DEFINITION = """
            select 'AGENT_RELEASE',tenant_id,id,status from agent_release
              where app_id=:app and tenant_id is not distinct from :tenant and definition_id=:id
            union all select 'AGENT_DRAFT',tenant_id,id,'DRAFT' from agent_draft
              where app_id=:app and tenant_id is not distinct from :tenant and definition_id=:id
            union all select 'AGENT_ALIAS',tenant_id,id,status from agent_alias
              where app_id=:app and tenant_id is not distinct from :tenant and definition_id=:id
            union all select 'AGENT_THREAD',tenant_id,id,'RETAINED' from agent_thread
              where source_app_id=:app and (:tenant is null or tenant_id=:tenant) and agent_definition_id=:id
            union all select 'AGENT_SCHEDULE',tenant_id,id,'BOUND' from agent_schedule_binding
              where app_id=:app and (:tenant is null or tenant_id=:tenant) and definition_id=:id
            union all select 'AGENT_HISTORY',tenant_id,id,'RETAINED' from agent_definition
              where app_id=:app and tenant_id is not distinct from :tenant and id=:id and last_release_no>0
                and not exists (select 1 from agent_release r where r.app_id=:app and r.definition_id=:id)
            """;
    private static final String CAPABILITY = """
            select 'AGENT_CAPABILITY',tenant_id,id,status from agent_capability_version
              where app_id=:app and tenant_id is not distinct from :tenant and capability_id=:id
            """;
    private static final String NATIVE_HISTORY = """
            union all select 'METADATA_SELECTION',tenant_id,parent_id,'RETAINED' from agent_metadata_publication_selection
              where app_id=:app and tenant_id is not distinct from :tenant and resource_type=:publication
                and (parent_id=:id or resource_code=:code)
            union all select 'METADATA_INSTALLATION',tenant_id,installation_id,'RETAINED'
              from agent_metadata_installation_publication
              where app_id=:app and tenant_id is not distinct from :tenant and resource_type=:publication
                and (parent_id=:id or resource_code=:code)
            union all select 'METADATA_HISTORY',owner_tenant_id,id,action from metadata_native_installation_action
              where owner_app_id=:app and owner_tenant_id is not distinct from :tenant
                and owner_scope=case when :tenant is null then 'APP' else 'TENANT' end
                and resource_type=:publication and resource_code=:code
            """;
    private static final String ALIAS = """
            select 'AGENT_SCHEDULE',tenant_id,id,'BOUND' from agent_schedule_binding where app_id=:app
              and (:tenant is null or tenant_id=:tenant) and definition_id=:definition and alias_name=:code
            """;
    private static final String MCP = """
            select 'MCP_DISCOVERY',tenant_id,id,discovery_status from agent_mcp_capability_snapshot
              where app_id=:app and tenant_id=:tenant and connection_id=:id
            union all select 'MCP_BINDING',tenant_id,id,'BOUND' from agent_mcp_auth_binding
              where app_id=:app and tenant_id=:tenant and connection_id=:id
            union all select 'MCP_SECRET_REF',tenant_id,id,'BOUND' from agent_mcp_connection
              where app_id=:app and tenant_id=:tenant and id=:id and secret_refs<>'{}'::jsonb
            union all select 'MCP_CREDENTIAL_HISTORY', :tenant, :id,'RETAINED' where :credentials
            union all select 'AGENT_CAPABILITY',tenant_id,id,status from agent_capability_version
              where app_id=:app and tenant_id=:tenant and execution_target='MCP'
                and input_schema #>> '{x-saasforge-mcp,connectionId}' = cast(:id as text)
            union all select 'AGENT_SKILL_RELEASE',tenant_id,id,status from agent_skill_release
              where app_id=:app and (tenant_id is null or tenant_id=:tenant)
                and content_payload->'resourceRefs' @> jsonb_build_array(jsonb_build_object('connectionCode',cast(:code as text)))
            """;
    private static final String VERSIONS = """
            select * from agent_version_impacts(:app,:tenant,:publication,:version,:abandon)
            """;

    // Ignore only the exact draft being removed. Retain the same history guards as Definition deletion.
    static String draftDeletionBlocked() {
        return "select exists(select 1 from (" + DEFINITION + NATIVE_HISTORY
                + ") refs(kind,tenant_id,id,status) where kind <> 'AGENT_DRAFT' or id <> :draft)";
    }

    static String page(Subject subject) {
        return PAGE.formatted(query(subject));
    }

    static String transition(Subject subject, String mutation) {
        return TRANSITION.formatted(query(subject), mutation);
    }

    // One installation can protect several ancestors of the same dependency.
    // Combine only after authorization so a hidden path cannot enrich a visible row.
    private static final String PAGE = """
            with classified as (
              select kind, id, status, visible, min(tenant_id) as tenant_id, bool_or(direct) as direct,
                     bool_or(blocking) as blocking, bool_or(in_flight) as in_flight
              from (
                select i.*, ((tenant_id is null or tenant_id=:acting) and (not via_skill or :skills) and
                  case kind
                    when 'AGENT_SKILL_RELEASE' then :skills
                    when 'AGENT_CAPABILITY' then :capabilities
                    when 'AGENT_RELEASE' then :definitions
                    when 'AGENT_DRAFT' then :definitions
                    when 'AGENT_ALIAS' then :definitions
                    when 'AGENT_POLICY' then :policies and (native_kind<>'AGENT_RELEASE' or :definitions)
                    when 'METADATA_INSTALLATION' then :installations and operation_tenant=:acting
                        and (native_kind<>'AGENT_RELEASE' or :definitions)
                    when 'AGENT_APPROVAL' then :approvals and actor_id=:actor
                    when 'AGENT_SESSION' then :runs and actor_id=:actor
                    when 'AGENT_TOOL_CALL' then :runs and actor_id=:actor
                    when 'AGENT_RUN' then :runs and actor_id=:actor
                    when 'MCP_DISCOVERY' then true
                    else false end) is true as visible from (%s) i
              ) permitted
              group by kind, id, status, visible
            )
            select s.*,p.* from (
                select count(*) filter (where visible) as total,
                       count(*) filter (where visible and blocking) as blocking_total,
                       count(*) filter (where visible and in_flight) as in_flight_total,
                       coalesce(bool_or(blocking),false) as blocked,coalesce(bool_or(not visible),false) as hidden
                from classified
            ) s left join lateral (
                -- Page from the closer end of the visible rows. The outer sort restores display order.
                (select * from classified
                  where visible and s.total - :offset - :limit >= :offset
                  order by direct desc,kind,tenant_id nulls first,id
                  limit :limit offset :offset)
                union all
                (select * from classified
                  where visible and s.total - :offset - :limit < :offset
                  order by direct,kind desc,tenant_id desc nulls last,id desc
                  limit least(:limit, greatest(0, s.total - :offset))
                  offset greatest(0, s.total - :offset - :limit))
            ) p on true order by p.direct desc,p.kind,p.tenant_id nulls first,p.id
            """;

    // Reuse the same pre-change references for the guard and ledger. Only the two outcome
    // flags leave PostgreSQL, even when the evidence contains many pages of history.
    private static final String TRANSITION = """
            with impacts as materialized (%s),
            guard as (
                select :requireUnused and exists(select 1 from impacts where blocking) as blocked
            ), changed as (
                %s and not (select blocked from guard) returning id
            ), recorded as (
                insert into agent_lifecycle_action(id,app_id,tenant_id,operation_tenant_id,actor_type,actor_id,
                    resource_type,resource_id,resource_code,version_id,action_type,result_status,expected_version_no,
                    result_version_no,idempotency_key,request_hash,reason,impact_snapshot,trace_id,occurred_at)
                select :operation,:app,:tenant,:acting,'SYS_USER',:actor,:kind,:id,:code,:version,:action,:result,
                    :expected,:expected+1,:key,:hash,:reason,
                    jsonb_build_object('definitionId',cast(:definition as text),'releaseId',cast(:release as text),
                        'references',coalesce((select jsonb_agg(jsonb_build_object(
                            'type',kind,'tenantId',tenant_id::text,'id',id::text,'status',status,
                            'direct',direct,'blocking',blocking,'inFlight',in_flight,
                            'nativeKind',native_kind,'operationTenantId',operation_tenant::text)
                            order by direct desc,kind,tenant_id nulls first,id) from impacts),'[]'::jsonb)),
                    :trace,:at
                from changed returning id
            )
            select blocked, exists(select 1 from recorded) as applied from guard
            """;
}
