-- AUDIT-ACTOR-001: immutable deletion facts for unsubmitted Agent Studio drafts.
-- Revision numbers continue across deletion. No draft content or credentials are retained here.
CREATE TABLE agent_draft_deletion (
    id bigint PRIMARY KEY CHECK (id > 0),
    app_id bigint NOT NULL CHECK (app_id > 0),
    tenant_id bigint,
    operation_tenant_id bigint NOT NULL CHECK (operation_tenant_id > 0),
    definition_id bigint NOT NULL CHECK (definition_id > 0),
    draft_id bigint NOT NULL UNIQUE CHECK (draft_id > 0),
    expected_version_no bigint NOT NULL CHECK (expected_version_no >= 0),
    result_version_no bigint NOT NULL CHECK (result_version_no = expected_version_no + 1),
    actor_type varchar(24) NOT NULL CHECK (actor_type = 'SYS_USER'),
    actor_id bigint NOT NULL CHECK (actor_id > 0),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    idempotency_key varchar(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$'),
    request_hash varchar(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    trace_id text,
    occurred_at timestamptz NOT NULL,
    CHECK (tenant_id IS NULL OR tenant_id = operation_tenant_id),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, operation_tenant_id, actor_id, idempotency_key),
    UNIQUE NULLS NOT DISTINCT (app_id, tenant_id, definition_id, result_version_no)
);

CREATE TRIGGER trg_agent_draft_deletion_immutable BEFORE UPDATE OR DELETE ON agent_draft_deletion
    FOR EACH ROW EXECUTE FUNCTION agent_reject_directory_action_mutation();
