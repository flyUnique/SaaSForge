-- AUDIT-ACTOR-001: immutable native action facts for skill retirement and deletion.
-- app_id/tenant_id identify the metadata owner. operation_tenant_id and actor_id identify
-- the authenticated operator, including for a skill shared across tenants of this App.
CREATE TABLE agent_skill_lifecycle_action (
    id bigint PRIMARY KEY CHECK (id > 0),
    app_id bigint NOT NULL CHECK (app_id > 0),
    tenant_id bigint,
    operation_tenant_id bigint NOT NULL CHECK (operation_tenant_id > 0),
    actor_type varchar(16) NOT NULL CHECK (actor_type = 'SYS_USER'),
    actor_id bigint NOT NULL CHECK (actor_id > 0),
    action_type varchar(24) NOT NULL CHECK (action_type IN ('RETIRE', 'SECURITY_RETIRE', 'DELETE_EMPTY')),
    definition_id bigint NOT NULL CHECK (definition_id > 0),
    skill_code varchar(140) NOT NULL CHECK (btrim(skill_code) <> ''),
    release_id bigint,
    expected_version_no bigint NOT NULL CHECK (expected_version_no >= 0),
    result_version_no bigint NOT NULL CHECK (result_version_no = expected_version_no + 1),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    idempotency_key varchar(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$'),
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    impact_snapshot jsonb NOT NULL CHECK (jsonb_typeof(impact_snapshot) = 'object'),
    trace_id text,
    occurred_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_agent_skill_action_owner CHECK (tenant_id IS NULL OR tenant_id = operation_tenant_id),
    CONSTRAINT ck_agent_skill_action_target CHECK (
        (action_type = 'DELETE_EMPTY' AND release_id IS NULL)
        OR (action_type IN ('RETIRE', 'SECURITY_RETIRE') AND release_id IS NOT NULL AND release_id > 0)
    ),
    CONSTRAINT uk_agent_skill_action_request UNIQUE NULLS NOT DISTINCT
        (app_id, tenant_id, operation_tenant_id, actor_id, idempotency_key),
    CONSTRAINT uk_agent_skill_action_target UNIQUE NULLS NOT DISTINCT
        (app_id, tenant_id, definition_id, release_id)
);

CREATE FUNCTION agent_reject_skill_action_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Agent skill lifecycle actions are immutable';
END;
$$;

CREATE TRIGGER trg_agent_skill_action_append_only
    BEFORE UPDATE OR DELETE ON agent_skill_lifecycle_action
    FOR EACH ROW EXECUTE FUNCTION agent_reject_skill_action_mutation();

-- Existing mutable configuration catalog: SYSTEM creation by this migration. No grants.
INSERT INTO sys_permission (
    id, tenant_id, permission_code, permission_name, permission_type, resource_code, action_code,
    status, description, created_at, updated_at, api_key_enabled, api_key_risk_level, app_id,
    metadata_scope, created_by_type, created_by_id, created_execution_reference,
    updated_by_type, updated_by_id, updated_execution_reference, version_no
) VALUES
    (2026121218235801, NULL, 'agent:skill:security-retire', '安全退役 Agent Skill', 'API', 'agent:skill', 'security-retire',
     'ACTIVE', '保留依赖和影响记录，立即撤销指定技能版本的使用资格', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
     false, 'FORBIDDEN', NULL, 'GLOBAL', 'SYSTEM', NULL, 'migration:V20261212182358',
     'SYSTEM', NULL, 'migration:V20261212182358', 0),
    (2026121218235802, NULL, 'agent:skill:delete', '删除空 Agent Skill 目录', 'API', 'agent:skill', 'delete',
     'ACTIVE', '仅删除从未产生版本、绑定和安装事实的空技能目录', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
     false, 'FORBIDDEN', NULL, 'GLOBAL', 'SYSTEM', NULL, 'migration:V20261212182358',
     'SYSTEM', NULL, 'migration:V20261212182358', 0);

-- Existing technical execution records include accepted history, not just active runs.
-- App-shared dependencies can have consumers in every tenant of the same App.
CREATE INDEX idx_agent_run_impact ON agent_run (source_app_id, agent_release_id, tenant_id, id);
-- Existing draft and session association facts, addressed from their precise source.
CREATE INDEX idx_agent_draft_skill_target ON agent_draft_skill (app_id, skill_release_id, tenant_id, draft_id);
CREATE INDEX idx_agent_session_impact
    ON agent_scope_source_dependency (source_app_id, source_kind, source_id, tenant_id, session_id);
