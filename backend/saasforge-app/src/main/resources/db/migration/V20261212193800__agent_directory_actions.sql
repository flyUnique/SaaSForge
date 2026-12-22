-- AUDIT-ACTOR-001: immutable operator actions. Original directories remain mutable
-- configuration, with separate last-modifier columns. Permission registration is SYSTEM.
CREATE TABLE agent_directory_action (
    id bigint PRIMARY KEY CHECK (id > 0),
    app_id bigint NOT NULL CHECK (app_id > 0),
    tenant_id bigint,
    operation_tenant_id bigint NOT NULL CHECK (operation_tenant_id > 0),
    actor_type varchar(24) NOT NULL CHECK (actor_type = 'SYS_USER'),
    actor_id bigint NOT NULL CHECK (actor_id > 0),
    resource_type varchar(24) NOT NULL CHECK (resource_type IN ('DEFINITION','ALIAS','CAPABILITY','SKILL','MCP')),
    resource_id bigint NOT NULL CHECK (resource_id > 0),
    resource_code varchar(200) NOT NULL CHECK (btrim(resource_code) <> ''),
    action_type varchar(12) NOT NULL CHECK (action_type IN ('ENABLE','DISABLE')),
    expected_version_no bigint NOT NULL CHECK (expected_version_no >= 0),
    result_version_no bigint NOT NULL CHECK (result_version_no = expected_version_no + 1),
    idempotency_key varchar(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$'),
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[a-f0-9]{64}$'),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    active_versions bigint NOT NULL CHECK (active_versions >= 0),
    active_aliases bigint NOT NULL CHECK (active_aliases >= 0),
    in_flight_runs bigint NOT NULL CHECK (in_flight_runs >= 0),
    trace_id text,
    occurred_at timestamptz NOT NULL,
    CHECK (tenant_id IS NULL OR tenant_id = operation_tenant_id),
    CHECK (resource_type <> 'MCP' OR tenant_id IS NOT NULL),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, operation_tenant_id, actor_id, resource_type, idempotency_key),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, resource_type, resource_id, result_version_no)
);

CREATE INDEX idx_agent_directory_disabled ON agent_directory_action (app_id, resource_type, resource_id, occurred_at)
    WHERE action_type = 'DISABLE';

-- Only live aliases and in-flight runs contribute to the directory impact preview.
-- The latter uses idx_agent_run_inflight_release from the Skill retirement migration.
CREATE INDEX idx_agent_directory_live_alias ON agent_alias (app_id, release_id, tenant_id)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_agent_directory_mcp_version ON agent_capability_version
    (app_id, tenant_id, (input_schema #>> '{x-saasforge-mcp,connectionId}'))
    WHERE status = 'ACTIVE' AND execution_target = 'MCP';

CREATE FUNCTION agent_reject_directory_action_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Agent directory actions are immutable';
END;
$$;

CREATE TRIGGER trg_agent_directory_action_append_only
    BEFORE UPDATE OR DELETE ON agent_directory_action
    FOR EACH ROW EXECUTE FUNCTION agent_reject_directory_action_mutation();

-- MCP is a mutable configuration. Normalize the status vocabulary without changing
-- configuration/security revisions, actor attribution, discovery or credentials.
ALTER TABLE agent_mcp_connection DROP CONSTRAINT ck_agent_mcp_connection_status;
UPDATE agent_mcp_connection SET status = 'ACTIVE' WHERE status = 'ENABLED';
ALTER TABLE agent_mcp_connection ADD CONSTRAINT ck_agent_mcp_connection_status CHECK (status IN ('ACTIVE','DISABLED'));

INSERT INTO sys_permission (
    id,tenant_id,permission_code,permission_name,permission_type,resource_code,action_code,status,description,
    created_at,updated_at,api_key_enabled,api_key_risk_level,app_id,metadata_scope,
    created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no
)
SELECT id, NULL, resource || ':' || action, label, 'API', resource, action, 'ACTIVE', label,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, false, 'FORBIDDEN', NULL, 'GLOBAL',
       'SYSTEM', NULL, 'migration:V20261212193800', 'SYSTEM', NULL, 'migration:V20261212193800', 0
  FROM (VALUES
    (2026121219380001, 'agent:definition', 'disable', '停用 Agent 定义或别名'),
    (2026121219380002, 'agent:definition', 'enable', '启用 Agent 定义或别名'),
    (2026121219380003, 'agent:skill', 'disable', '停用 Agent 技能目录'),
    (2026121219380004, 'agent:skill', 'enable', '启用 Agent 技能目录'),
    (2026121219380005, 'agent:capability', 'disable', '停用 Agent 能力目录'),
    (2026121219380006, 'agent:capability', 'enable', '启用 Agent 能力目录'),
    (2026121219380007, 'agent:mcp', 'disable', '停用 MCP 连接'),
    (2026121219380008, 'agent:mcp', 'enable', '启用 MCP 连接')
  ) AS actions(id, resource, action, label);

-- Exact immutable edges only. A missing or out-of-scope version produces a failed
-- dependency, never a lookup by code or a fallback to another tenant or App.
CREATE FUNCTION agent_directory_graph(p_app bigint, p_tenant bigint, p_kind text, p_version bigint)
RETURNS TABLE (kind text, resource_id bigint, owner_tenant bigint, version_id bigint,
               parent_active boolean, version_active boolean)
LANGUAGE sql STABLE AS $$
    WITH RECURSIVE nodes(kind, id) AS (
        SELECT p_kind, p_version
        UNION
        SELECT child.kind, child.id FROM nodes n CROSS JOIN LATERAL (
            SELECT 'SKILL' AS kind, b.skill_release_id AS id FROM agent_release_skill b
             WHERE n.kind = 'DEFINITION' AND b.app_id = p_app AND b.agent_release_id = n.id
               AND (b.tenant_id IS NULL OR b.tenant_id = p_tenant)
            UNION ALL
            SELECT 'CAPABILITY', b.capability_version_id FROM agent_release_capability b
             WHERE n.kind = 'DEFINITION' AND b.app_id = p_app AND b.agent_release_id = n.id
               AND (b.tenant_id IS NULL OR b.tenant_id = p_tenant)
            UNION ALL
            SELECT 'SKILL', b.dependency_release_id FROM agent_skill_release_skill b
             WHERE n.kind = 'SKILL' AND b.app_id = p_app AND b.skill_release_id = n.id
               AND (b.tenant_id IS NULL OR b.tenant_id = p_tenant)
            UNION ALL
            SELECT 'CAPABILITY', b.capability_version_id FROM agent_skill_release_capability b
             WHERE n.kind = 'SKILL' AND b.app_id = p_app AND b.skill_release_id = n.id
               AND (b.tenant_id IS NULL OR b.tenant_id = p_tenant)
            UNION ALL
            SELECT 'CAPABILITY', c.compensation_capability_version_id FROM agent_capability_version c
             WHERE n.kind = 'CAPABILITY' AND c.app_id = p_app AND c.id = n.id
               AND c.compensation_capability_version_id IS NOT NULL
               AND (c.tenant_id IS NULL OR c.tenant_id = p_tenant)
        ) child
    )
    SELECT n.kind, d.id, d.tenant_id, n.id, d.status='ACTIVE', r.status IN ('ACTIVE','STAGED')
      FROM nodes n LEFT JOIN agent_release r ON r.id=n.id AND r.app_id=p_app AND (r.tenant_id IS NULL OR r.tenant_id=p_tenant)
      LEFT JOIN agent_definition d ON d.id=r.definition_id AND d.app_id=r.app_id AND d.tenant_id IS NOT DISTINCT FROM r.tenant_id
      WHERE n.kind='DEFINITION'
    UNION ALL
    -- A root may itself be awaiting activation. Descendant skills must already be active.
    SELECT n.kind, d.id, d.tenant_id, n.id, d.status='ACTIVE',
           r.status='ACTIVE' OR (p_kind='SKILL' AND n.id=p_version AND r.status='STAGED')
      FROM nodes n LEFT JOIN agent_skill_release r ON r.id=n.id AND r.app_id=p_app AND (r.tenant_id IS NULL OR r.tenant_id=p_tenant)
      LEFT JOIN agent_skill_definition d ON d.id=r.definition_id AND d.app_id=r.app_id AND d.tenant_id IS NOT DISTINCT FROM r.tenant_id
      WHERE n.kind='SKILL'
    UNION ALL
    SELECT n.kind, c.id, c.tenant_id, n.id, c.status='ACTIVE', v.status='ACTIVE'
      FROM nodes n LEFT JOIN agent_capability_version v ON v.id=n.id AND v.app_id=p_app AND (v.tenant_id IS NULL OR v.tenant_id=p_tenant)
      LEFT JOIN agent_capability c ON c.id=v.capability_id AND c.app_id=v.app_id AND c.tenant_id IS NOT DISTINCT FROM v.tenant_id
      WHERE n.kind='CAPABILITY'
    UNION ALL
    SELECT 'MCP', m.id, m.tenant_id, n.id, m.status='ACTIVE',
           m.version_no::text = (v.input_schema #>> '{x-saasforge-mcp,connectionVersionNo}')
      FROM nodes n JOIN agent_capability_version v ON v.id=n.id AND v.app_id=p_app
           AND v.tenant_id=p_tenant AND v.execution_target='MCP'
      LEFT JOIN agent_mcp_connection m ON m.app_id=p_app AND m.tenant_id=p_tenant
           AND m.id::text = (v.input_schema #>> '{x-saasforge-mcp,connectionId}')
           AND m.connection_code = (v.input_schema #>> '{x-saasforge-mcp,connectionCode}')
      WHERE n.kind='CAPABILITY'
    UNION ALL
    SELECT 'MCP', m.id, m.tenant_id, n.id, m.status='ACTIVE', m.id IS NOT NULL
      FROM nodes n JOIN agent_skill_release r ON r.app_id=p_app AND r.id=n.id
           AND (r.tenant_id IS NULL OR r.tenant_id=p_tenant)
      CROSS JOIN LATERAL jsonb_array_elements(r.content_payload->'resourceRefs') ref
      LEFT JOIN agent_mcp_connection m ON m.app_id=p_app AND m.tenant_id=p_tenant
           AND m.connection_code = ref->>'connectionCode'
      WHERE n.kind='SKILL' AND p_tenant IS NOT NULL AND ref ? 'connectionCode'
$$;

-- Lock only on short admission transactions. The second read after waiting checks
-- current status and immutable disable history even if an operator already re-enabled.
CREATE FUNCTION agent_directory_admit(p_app bigint, p_tenant bigint, p_kind text, p_version bigint,
    p_lock boolean, p_since timestamptz, p_enabling bigint)
RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE
    dependency record;
BEGIN
    IF p_lock THEN
        FOR dependency IN
            SELECT DISTINCT g.kind,g.resource_id,g.version_id FROM agent_directory_graph(p_app,p_tenant,p_kind,p_version) g
            ORDER BY g.kind,g.version_id,g.resource_id
        LOOP
            IF dependency.kind='CAPABILITY' THEN
                PERFORM v.id FROM agent_capability_version v JOIN agent_capability c ON c.id = v.capability_id AND c.app_id = v.app_id
                    WHERE v.app_id=p_app AND v.id=dependency.version_id AND c.id=dependency.resource_id FOR SHARE OF v,c;
            ELSIF dependency.kind='DEFINITION' THEN
                PERFORM d.id FROM agent_definition d WHERE d.app_id=p_app AND d.id=dependency.resource_id FOR SHARE;
            ELSIF dependency.kind='MCP' THEN
                PERFORM m.id FROM agent_mcp_connection m WHERE m.app_id=p_app AND m.tenant_id=p_tenant AND m.id=dependency.resource_id FOR SHARE;
            ELSIF dependency.kind='SKILL' THEN
                PERFORM r.id FROM agent_skill_release r JOIN agent_skill_definition d ON d.id=r.definition_id AND d.app_id = r.app_id
                    WHERE r.app_id=p_app AND r.id=dependency.version_id AND d.id=dependency.resource_id FOR SHARE OF r,d;
            END IF;
        END LOOP;
    END IF;
    RETURN NOT EXISTS (
        SELECT 1 FROM agent_directory_graph(p_app,p_tenant,p_kind,p_version) g
         WHERE g.resource_id IS NULL OR g.version_active IS NOT TRUE
            OR (g.parent_active IS NOT TRUE AND (p_enabling IS NULL OR g.kind <> p_kind OR g.resource_id <> p_enabling))
            OR (p_since IS NOT NULL AND EXISTS (
                SELECT 1 FROM agent_directory_action a WHERE a.app_id=p_app AND a.resource_type=g.kind
                   AND a.resource_id=g.resource_id AND a.tenant_id IS NOT DISTINCT FROM g.owner_tenant
                   AND a.action_type='DISABLE' AND a.occurred_at>=p_since))
    );
END;
$$;
