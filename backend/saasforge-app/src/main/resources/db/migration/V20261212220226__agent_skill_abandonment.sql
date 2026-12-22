-- AUDIT-ACTOR-001: frozen Skill content retains its lifecycle metadata.
-- The authenticated SYS_USER, timestamp and reason for abandonment belong to
-- the immutable action log, never to the publication or retirement fields.
ALTER TABLE agent_skill_lifecycle_action
    DROP CONSTRAINT agent_skill_lifecycle_action_action_type_check,
    DROP CONSTRAINT ck_agent_skill_action_target,
    ADD CONSTRAINT ck_agent_skill_action_type CHECK (action_type IN ('RETIRE','SECURITY_RETIRE','ABANDON','DELETE_EMPTY')),
    ADD CONSTRAINT ck_agent_skill_action_target CHECK (
        (action_type='DELETE_EMPTY' AND release_id IS NULL)
        OR (action_type IN ('RETIRE','SECURITY_RETIRE','ABANDON') AND release_id IS NOT NULL AND release_id>0)
    );

ALTER TABLE agent_skill_release
    DROP CONSTRAINT ck_agent_skill_release_status,
    DROP CONSTRAINT ck_agent_skill_release_lifecycle,
    ADD CONSTRAINT ck_agent_skill_release_status CHECK (status IN ('STAGED','ACTIVE','RETIRED','ABANDONED')),
    ADD CONSTRAINT ck_agent_skill_release_lifecycle CHECK (
        (status IN ('STAGED','ABANDONED') AND published_by_type IS NULL AND published_by_id IS NULL
            AND published_at IS NULL AND retired_by_type IS NULL AND retired_by_id IS NULL AND retired_at IS NULL)
        OR (status='ACTIVE' AND published_by_type IS NOT NULL AND published_by_id IS NOT NULL
            AND published_at IS NOT NULL AND retired_by_type IS NULL AND retired_by_id IS NULL AND retired_at IS NULL)
        OR (status='RETIRED' AND published_by_type IS NOT NULL AND published_by_id IS NOT NULL
            AND published_at IS NOT NULL AND retired_by_type IS NOT NULL AND retired_by_id IS NOT NULL AND retired_at IS NOT NULL)
    );

CREATE OR REPLACE FUNCTION guard_agent_skill_native_history() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'Agent skill native history is immutable'; END IF;
    IF (to_jsonb(NEW) - ARRAY['status','published_by_type','published_by_id','published_at','retired_by_type','retired_by_id','retired_at','updated_at','version_no'])
       IS DISTINCT FROM
       (to_jsonb(OLD) - ARRAY['status','published_by_type','published_by_id','published_at','retired_by_type','retired_by_id','retired_at','updated_at','version_no']) THEN
        RAISE EXCEPTION 'Agent skill native content is immutable';
    END IF;
    IF NEW IS NOT DISTINCT FROM OLD THEN RETURN NEW; END IF;
    IF NOT ((OLD.status='STAGED' AND NEW.status IN ('ACTIVE','ABANDONED')) OR (OLD.status='ACTIVE' AND NEW.status='RETIRED'))
            OR NEW.version_no <> OLD.version_no + 1 THEN
        RAISE EXCEPTION 'Agent skill native lifecycle cannot be rewritten';
    END IF;
    IF OLD.status='ACTIVE' AND (NEW.published_by_type IS DISTINCT FROM OLD.published_by_type
            OR NEW.published_by_id IS DISTINCT FROM OLD.published_by_id OR NEW.published_at IS DISTINCT FROM OLD.published_at) THEN
        RAISE EXCEPTION 'Agent skill native publication facts are immutable';
    END IF;
    RETURN NEW;
END $$;
