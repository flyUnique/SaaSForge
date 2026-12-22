-- Technical directory synchronization runs. Index the outstanding reconciliation candidates.
CREATE INDEX ix_directory_run_unsettled_job
    ON iam_user_directory_sync_run (requested_at, id)
    INCLUDE (source_app_id, tenant_id, job_id)
    WHERE status IN ('QUEUED', 'RUNNING') AND job_id IS NOT NULL;
