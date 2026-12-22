-- Immutable release bindings (association facts). Shared skills can be referenced by any
-- tenant of this App. The target version must precede tenant_id for these reverse lookups.
CREATE INDEX idx_agent_release_skill_target
    ON agent_release_skill (app_id, skill_release_id, tenant_id, agent_release_id);

CREATE INDEX idx_agent_skill_dependency_target
    ON agent_skill_release_skill (app_id, dependency_release_id, tenant_id, skill_release_id);

-- Technical execution and installation records. Only outstanding runs and restorable
-- Skill publications need to participate in the retirement check.
CREATE INDEX idx_agent_run_inflight_release
    ON agent_run (source_app_id, agent_release_id, tenant_id)
    WHERE status IN ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED');

CREATE INDEX idx_agent_skill_publication_previous
    ON agent_metadata_installation_publication (app_id, previous_selected_version_id, tenant_id)
    WHERE resource_type = 'AGENT_SKILL_RELEASE' AND disposition = 'CURRENT';
