-- AUDIT-ACTOR-001: immutable association actions. Current bindings remain in sys_role_data_scope.
-- No historical actor is inferred for grants created before this migration.
CREATE TABLE sys_role_data_scope_action (
    id bigint PRIMARY KEY,
    tenant_id bigint NOT NULL,
    source_app_id bigint NOT NULL,
    role_id bigint NOT NULL,
    data_scope_id bigint NOT NULL,
    grant_id bigint NOT NULL,
    action_type varchar(16) NOT NULL CHECK (action_type IN ('GRANTED', 'REVOKED')),
    origin varchar(24) NOT NULL,
    actor_type varchar(16) NOT NULL,
    actor_id bigint,
    initialization_execution_id bigint,
    trace_id text,
    acted_at timestamp with time zone NOT NULL,
    CONSTRAINT sys_role_scope_action_once UNIQUE (tenant_id, grant_id, action_type),
    CONSTRAINT sys_role_scope_action_actor CHECK (
        (origin IN ('ROLE_MAINTENANCE', 'ROLE_DELETION', 'TENANT_DELETION')
         AND actor_type = 'SYS_USER' AND actor_id IS NOT NULL AND actor_id > 0
         AND initialization_execution_id IS NULL
         AND (origin = 'ROLE_MAINTENANCE' OR action_type = 'REVOKED'))
        OR
        (origin = 'INITIALIZATION' AND action_type = 'GRANTED'
         AND actor_type = 'SYSTEM' AND actor_id IS NULL
         AND initialization_execution_id IS NOT NULL AND initialization_execution_id > 0)
    )
);

CREATE INDEX sys_role_scope_action_role_time
    ON sys_role_data_scope_action (tenant_id, role_id, acted_at DESC, id DESC);

CREATE FUNCTION iam_reject_scope_action_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Role data scope actions are immutable';
END;
$$;

CREATE TRIGGER iam_role_scope_action_append_only
    BEFORE UPDATE OR DELETE ON sys_role_data_scope_action
    FOR EACH ROW EXECUTE FUNCTION iam_reject_scope_action_mutation();
