-- Immutable execution authority: a manual acceptance belongs to the initiating SYS_USER.
-- The request and its digest are written only with the initial authority. No input values are duplicated.
ALTER TABLE workflow_run_execution_authority
    ADD COLUMN manual_start_request_id varchar(36),
    ADD COLUMN manual_start_digest varchar(71),
    ADD CONSTRAINT ck_workflow_manual_start_request CHECK (
        (manual_start_request_id IS NULL AND manual_start_digest IS NULL)
        OR (manual_start_request_id IS NOT NULL AND manual_start_digest IS NOT NULL
            AND principal_type = 'SYS_USER' AND authentication_method = 'BEARER'
            AND manual_start_request_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
            AND manual_start_digest ~ '^sha256:[0-9a-f]{64}$')
    );

CREATE UNIQUE INDEX uk_workflow_manual_start_request
    ON workflow_run_execution_authority (source_app_id, tenant_id, principal_id, manual_start_request_id)
    WHERE manual_start_request_id IS NOT NULL;
