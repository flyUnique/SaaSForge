-- AUDIT-ACTOR-001: immutable action facts for authenticated SYS_USER operations.
-- Capability versions remain immutable content with a mutable lifecycle. An abandonment
-- actor, reason and timestamp live in the append-only action, never in retirement fields.
CREATE TABLE agent_lifecycle_action (
    id bigint PRIMARY KEY CHECK (id > 0),
    app_id bigint NOT NULL CHECK (app_id > 0),
    tenant_id bigint,
    operation_tenant_id bigint NOT NULL CHECK (operation_tenant_id > 0),
    actor_type varchar(24) NOT NULL CHECK (actor_type = 'SYS_USER'),
    actor_id bigint NOT NULL CHECK (actor_id > 0),
    resource_type varchar(24) NOT NULL CHECK (resource_type IN ('DEFINITION','CAPABILITY','ALIAS','MCP')),
    resource_id bigint NOT NULL CHECK (resource_id > 0),
    resource_code varchar(200) NOT NULL CHECK (btrim(resource_code) <> ''),
    version_id bigint CHECK (version_id > 0),
    action_type varchar(24) NOT NULL,
    result_status varchar(24) NOT NULL,
    expected_version_no bigint NOT NULL CHECK (expected_version_no >= 0),
    result_version_no bigint NOT NULL CHECK (result_version_no = expected_version_no + 1),
    idempotency_key varchar(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$'),
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    impact_snapshot jsonb NOT NULL CHECK (jsonb_typeof(impact_snapshot) = 'object'),
    trace_id text,
    occurred_at timestamptz NOT NULL,
    CHECK (tenant_id IS NULL OR tenant_id = operation_tenant_id),
    CHECK (resource_type <> 'MCP' OR tenant_id IS NOT NULL),
    CHECK ((version_id IS NOT NULL AND resource_type IN ('DEFINITION','CAPABILITY') AND
          ((action_type IN ('RETIRE','SECURITY_RETIRE') AND result_status='RETIRED') OR
           (action_type='ABANDON' AND result_status='ABANDONED'))) OR
           (version_id IS NULL AND action_type='DELETE' AND resource_type<>'ALIAS' AND result_status='DELETED') OR
           (version_id IS NULL AND action_type='UNBIND' AND resource_type='ALIAS' AND result_status='UNBOUND')),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, operation_tenant_id, actor_id, resource_type, idempotency_key),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, resource_type, resource_id, version_id)
);

CREATE TRIGGER trg_agent_lifecycle_action_immutable BEFORE UPDATE OR DELETE ON agent_lifecycle_action
    FOR EACH ROW EXECUTE FUNCTION agent_reject_directory_action_mutation();

ALTER TABLE agent_capability_version
    DROP CONSTRAINT ck_agent_capability_version_status,
    DROP CONSTRAINT ck_agent_capability_version_retired,
    ADD CONSTRAINT ck_agent_capability_version_status CHECK (status IN ('STAGED','ACTIVE','RETIRED','ABANDONED')),
    ADD CONSTRAINT ck_agent_capability_version_retired CHECK (
        (status IN ('STAGED','ABANDONED') AND published_at IS NULL AND retired_by IS NULL AND retired_at IS NULL)
        OR (status='ACTIVE' AND published_at IS NOT NULL AND retired_by IS NULL AND retired_at IS NULL)
        OR (status='RETIRED' AND published_at IS NOT NULL AND retired_by IS NOT NULL AND retired_at IS NOT NULL));

CREATE OR REPLACE FUNCTION prevent_agent_capability_content_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'Capability native history is immutable'; END IF;
    IF (to_jsonb(NEW) - ARRAY['status','published_at','retired_by','retired_at','updated_at','version_no'])
        IS DISTINCT FROM
       (to_jsonb(OLD) - ARRAY['status','published_at','retired_by','retired_at','updated_at','version_no']) THEN
        RAISE EXCEPTION 'Capability native content is immutable';
    END IF;
    IF NEW IS NOT DISTINCT FROM OLD THEN RETURN NEW; END IF;
    IF NOT ((OLD.status='STAGED' AND NEW.status IN ('ACTIVE','ABANDONED'))
            OR (OLD.status='ACTIVE' AND NEW.status='RETIRED')) OR NEW.version_no <> OLD.version_no+1 THEN
        RAISE EXCEPTION 'Capability native lifecycle cannot be rewritten';
    END IF;
    IF OLD.published_at IS NOT NULL AND NEW.published_at IS DISTINCT FROM OLD.published_at THEN
        RAISE EXCEPTION 'Capability publication fact is immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE INDEX idx_agent_lifecycle_cap_compensation ON agent_capability_version
    (app_id, compensation_capability_version_id, tenant_id) WHERE compensation_capability_version_id IS NOT NULL;
CREATE INDEX idx_agent_lifecycle_draft_cap ON agent_draft_capability (app_id, capability_version_id, tenant_id, draft_id);
CREATE INDEX idx_agent_lifecycle_draft_base ON agent_draft (app_id, base_release_id, tenant_id);
CREATE INDEX idx_agent_lifecycle_draft_frozen ON agent_draft (app_id, materialized_release_id, tenant_id);
CREATE INDEX idx_agent_lifecycle_sessions ON agent_scope_session (source_app_id, agent_release_id, tenant_id);
CREATE INDEX idx_agent_lifecycle_mcp_version ON agent_capability_version
    (app_id, tenant_id, (input_schema #>> '{x-saasforge-mcp,connectionId}')) WHERE execution_target='MCP';
CREATE INDEX idx_agent_lifecycle_mcp_skills ON agent_skill_release USING gin ((content_payload->'resourceRefs') jsonb_path_ops);

INSERT INTO sys_permission (
    id,tenant_id,permission_code,permission_name,permission_type,resource_code,action_code,status,description,
    created_at,updated_at,api_key_enabled,api_key_risk_level,app_id,metadata_scope,
    created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no
)
SELECT id, NULL, resource || ':' || action, label, 'API', resource, action, 'ACTIVE', label,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, false, 'FORBIDDEN', NULL, 'GLOBAL',
       'SYSTEM', NULL, 'migration:V20261212212337', 'SYSTEM', NULL, 'migration:V20261212212337', 0
  FROM (VALUES
    (2026121221233701, 'agent:definition', 'security-retire', '安全退役 Agent 版本'),
    (2026121221233702, 'agent:capability', 'security-retire', '安全退役 Agent 能力版本'),
    (2026121221233703, 'agent:definition', 'delete', '删除未使用的 Agent 定义'),
    (2026121221233704, 'agent:capability', 'delete', '删除空的 Agent 能力目录'),
    (2026121221233705, 'agent:definition', 'unbind', '解除已停用的 Agent 别名绑定'),
    (2026121221233706, 'agent:mcp', 'delete', '删除未使用的 MCP 连接')
  ) AS actions(id, resource, action, label);

-- Read-only reverse closure, shared by preflight, locked retirement, restoration and staged cleanup.
-- UNION reaches a fixed point even on a cycle. Depth saturates at two because only directness is exposed.
CREATE FUNCTION agent_version_impacts(p_app bigint, p_tenant bigint, p_publication text, p_version bigint, p_abandon boolean)
RETURNS TABLE(kind text, tenant_id bigint, id bigint, status text, direct boolean, blocking boolean, in_flight boolean,
              actor_id bigint, via_skill boolean, native_kind text, operation_tenant bigint)
LANGUAGE sql STABLE AS $$
    with recursive walk(kind,tenant_id,id,depth,via_skill) as (
        select cast(p_publication as text),p_tenant,p_version,0,false
        union
        select n.kind,n.tenant_id,n.id,least(2,w.depth+1),w.via_skill or n.kind='AGENT_SKILL_RELEASE'
        from walk w cross join lateral (
            select 'AGENT_CAPABILITY' as kind,tenant_id,id from agent_capability_version
             where w.kind='AGENT_CAPABILITY' and app_id=p_app and compensation_capability_version_id=w.id
            union all select 'AGENT_SKILL_RELEASE',tenant_id,skill_release_id from agent_skill_release_capability
             where w.kind='AGENT_CAPABILITY' and app_id=p_app and capability_version_id=w.id
            union all select 'AGENT_SKILL_RELEASE',tenant_id,skill_release_id from agent_skill_release_skill
             where w.kind='AGENT_SKILL_RELEASE' and app_id=p_app and dependency_release_id=w.id
            union all select 'AGENT_RELEASE',tenant_id,agent_release_id from agent_release_capability
             where w.kind='AGENT_CAPABILITY' and app_id=p_app and capability_version_id=w.id
            union all select 'AGENT_RELEASE',tenant_id,agent_release_id from agent_release_skill
             where w.kind='AGENT_SKILL_RELEASE' and app_id=p_app and skill_release_id=w.id
        ) n where w.tenant_id is null or n.tenant_id=w.tenant_id
    ), nodes as (
        select kind,tenant_id,id,min(depth) as depth,bool_and(via_skill) as via_skill
        from walk group by kind,tenant_id,id
    ), versions as (
        select n.*,v.status,v.parent_id from nodes n cross join lateral (
            select status,definition_id as parent_id from agent_release
              where n.kind='AGENT_RELEASE' and app_id=p_app and id=n.id and tenant_id is not distinct from n.tenant_id
            union all select status,definition_id from agent_skill_release
              where n.kind='AGENT_SKILL_RELEASE' and app_id=p_app and id=n.id and tenant_id is not distinct from n.tenant_id
            union all select status,capability_id from agent_capability_version
              where n.kind='AGENT_CAPABILITY' and app_id=p_app and id=n.id and tenant_id is not distinct from n.tenant_id
        ) v
    ), agents as (select * from versions where kind='AGENT_RELEASE'),
    runs as (
        select r.id,r.tenant_id,r.status,a.depth,a.via_skill,
               r.status in ('QUEUED','RUNNING','WAITING_APPROVAL','CANCEL_REQUESTED') as pending,
               case when t.created_by_type='SYS_USER' then t.created_by_id end as actor
          from agents a join agent_run r on r.source_app_id=p_app and r.agent_release_id=a.id
            and (a.tenant_id is null or a.tenant_id=r.tenant_id)
          left join agent_thread t on t.source_app_id=p_app and t.tenant_id=r.tenant_id
            and t.id=r.thread_id and t.agent_release_id=a.id
    ), drafts as (
        select d.id,d.tenant_id,v.depth,v.via_skill from versions v cross join lateral (
            select id,tenant_id from agent_draft where v.kind='AGENT_RELEASE' and app_id=p_app
              and (base_release_id=v.id or materialized_release_id=v.id)
            union all select draft_id,tenant_id from agent_draft_capability
              where v.kind='AGENT_CAPABILITY' and app_id=p_app and capability_version_id=v.id
            union all select draft_id,tenant_id from agent_draft_skill
              where v.kind='AGENT_SKILL_RELEASE' and app_id=p_app and skill_release_id=v.id
        ) d where v.tenant_id is null or v.tenant_id=d.tenant_id
    ), impacts(kind,tenant_id,id,status,direct,blocking,in_flight,actor_id,via_skill,native_kind,operation_tenant) as (
        select kind,tenant_id,id,status,depth=1,status='ACTIVE' or p_abandon,false,null::bigint,via_skill,
               null::varchar,null::bigint from versions where depth>0
        union all select 'AGENT_ALIAS',x.tenant_id,x.id,x.status,a.depth=0,x.status='ACTIVE' or p_abandon,
               false,null,a.via_skill,null,null
          from agents a join agent_alias x on x.app_id=p_app and x.definition_id=a.parent_id and x.release_id=a.id
            and x.tenant_id is not distinct from a.tenant_id
        union all select 'AGENT_POLICY',p.tenant_id,p.id,p.status,v.depth=0,true,false,null,v.via_skill,v.kind,null
          from versions v join agent_policy p on p.app_id=p_app and p.tenant_id is not distinct from v.tenant_id
           and p.scope_ref_id=v.id and p.status='ACTIVE' and
            ((v.kind='AGENT_RELEASE' and p.policy_scope='AGENT_RELEASE')
              or (v.kind='AGENT_CAPABILITY' and p.policy_scope='CAPABILITY'))
        union all select 'AGENT_DRAFT',tenant_id,id,'DRAFT',min(depth)=0,p_abandon,false,null,bool_and(via_skill),null,null
          from drafts group by tenant_id,id
        union all select 'AGENT_RUN',tenant_id,id,status,depth=0,pending or p_abandon,pending,actor,via_skill,null,null from runs
        union all select 'AGENT_APPROVAL',p.tenant_id,p.id,p.status,false,
               r.pending and p.status in ('PENDING','APPROVED'),r.pending and p.status in ('PENDING','APPROVED'),
               r.actor,r.via_skill,null,null
          from runs r join agent_approval p on p.source_app_id=p_app and p.tenant_id=r.tenant_id and p.run_id=r.id
        union all select 'AGENT_TOOL_CALL',c.tenant_id,c.id,c.status,false,
               (r.pending and c.status in ('PROPOSED','WAITING_APPROVAL','APPROVED')) or c.status='EXECUTING',
               c.status in ('EXECUTING','UNKNOWN') or (r.pending and c.status in ('PROPOSED','WAITING_APPROVAL','APPROVED')),
               r.actor,r.via_skill,null,null
          from runs r join agent_tool_call c on c.source_app_id=p_app and c.tenant_id=r.tenant_id and c.run_id=r.id
        union all select 'AGENT_SESSION',s.tenant_id,s.id,
               case when s.invalidated_at is not null then 'INVALIDATED'
                    when s.execution_blocked_at is not null then 'BLOCKED' else 'ACTIVE' end,
               a.depth=0,p_abandon or r.pending is true,r.pending is true,
               case when s.requested_by_type='SYS_USER' then s.requested_by_id end,a.via_skill,null,null
          from agents a join agent_scope_session s on s.source_app_id=p_app and s.agent_release_id=a.id
           and (a.tenant_id is null or a.tenant_id=s.tenant_id)
          left join runs r on r.id=s.active_run_id and r.tenant_id=s.tenant_id
        union all select 'METADATA_INSTALLATION',p.tenant_id,p.installation_id,'CURRENT',v.depth=0,true,
               false,null,v.via_skill,v.kind,i.operation_tenant_id
          from versions v join agent_metadata_installation_publication p on p.resource_type=v.kind and p.app_id=p_app
           and p.tenant_id is not distinct from v.tenant_id and p.parent_id=v.parent_id
           and p.disposition='CURRENT' and p.previous_selected_version_id=v.id
          join agent_metadata_publication_selection s on s.app_id=p.app_id and s.resource_type=p.resource_type
           and s.tenant_id is not distinct from p.tenant_id and s.parent_id=p.parent_id
           and s.resource_code=p.resource_code and s.selected_version_id=p.native_version_id
          left join metadata_native_installation_action i on i.id=p.installation_action_id and i.action='INSTALL'
           and i.entry_app_id=p.app_id and i.owner_app_id=p.app_id and i.owner_tenant_id is not distinct from p.tenant_id
           and i.installation_id=p.installation_id and i.resource_type=p.resource_type and i.native_version_id=p.native_version_id
    )
    select i.kind::text,i.tenant_id,i.id,i.status::text,i.direct,i.blocking,i.in_flight,
           i.actor_id,i.via_skill,i.native_kind::text,i.operation_tenant
      from impacts i
$$;
