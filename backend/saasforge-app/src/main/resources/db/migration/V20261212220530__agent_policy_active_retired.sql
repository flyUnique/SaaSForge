-- AUDIT-ACTOR-001: immutable policy revisions with their activation and retirement
-- actors. No policy history is rewritten and no operator is synthesized.
-- Preflight: SELECT count(*) FROM agent_policy WHERE status='STAGED' must return zero.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM agent_policy WHERE status='STAGED') THEN
        RAISE EXCEPTION 'Agent policy migration cannot proceed with STAGED history; review the affected policy revisions before upgrading';
    END IF;
END $$;

ALTER TABLE agent_policy
    DROP CONSTRAINT ck_agent_policy_status,
    DROP CONSTRAINT ck_agent_policy_lifecycle,
    ADD CONSTRAINT ck_agent_policy_status CHECK (status IN ('ACTIVE','RETIRED')),
    ADD CONSTRAINT ck_agent_policy_lifecycle CHECK (
        activated_by IS NOT NULL AND activated_by>0 AND activated_at IS NOT NULL
        AND ((status='ACTIVE' AND retired_by IS NULL AND retired_at IS NULL)
          OR (status='RETIRED' AND retired_by IS NOT NULL AND retired_by>0 AND retired_at IS NOT NULL))
    );
