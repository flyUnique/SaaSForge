ALTER TABLE public.sys_user_external_identity
    ADD COLUMN tenant_id bigint;

-- Existing rows are mapped only through an explicit persisted tenant relation.
-- Rows without a unique directory-run or user-membership mapping abort this migration.
-- Tenant assignment is a migration fact update, so the old state-transition guards are
-- paused only for these updates and are restored before the new constraints are installed.
ALTER TABLE public.sys_user_external_identity
    DISABLE TRIGGER external_identity_authority_guard,
    DISABLE TRIGGER external_identity_coordinate_guard,
    DISABLE TRIGGER external_identity_maintenance_guard;

ALTER TABLE public.auth_external_login_attempt
    DISABLE TRIGGER external_attempt_authority_guard,
    DISABLE TRIGGER external_login_attempt_guard;

DO $$
DECLARE
    conflicting_identity_count bigint;
BEGIN
    SELECT count(*) INTO conflicting_identity_count
    FROM public.sys_user_external_identity identity_row
    JOIN public.iam_user_directory_sync_run sync_run ON sync_run.id = identity_row.last_sync_run_id
    JOIN (
        SELECT user_id, min(tenant_id) AS tenant_id
        FROM public.sys_user_tenant
        WHERE status = 'ACTIVE'
        GROUP BY user_id
        HAVING count(DISTINCT tenant_id) = 1
    ) membership ON membership.user_id = identity_row.user_id
    WHERE sync_run.tenant_id <> membership.tenant_id;
    IF conflicting_identity_count > 0 THEN
        RAISE EXCEPTION USING
            MESSAGE = format('TENANT_MAPPING_REQUIRED conflicting_identity_mappings=%s', conflicting_identity_count),
            ERRCODE = '23514';
    END IF;
END $$;

UPDATE public.sys_user_external_identity identity_row
SET tenant_id = sync_run.tenant_id,
    updated_at = GREATEST(identity_row.updated_at, CURRENT_TIMESTAMP),
    version_no = identity_row.version_no + 1
FROM public.iam_user_directory_sync_run sync_run
WHERE identity_row.tenant_id IS NULL
  AND identity_row.last_sync_run_id = sync_run.id;

UPDATE public.sys_user_external_identity identity_row
SET tenant_id = membership.tenant_id,
    updated_at = GREATEST(identity_row.updated_at, CURRENT_TIMESTAMP),
    version_no = identity_row.version_no + 1
FROM (
    SELECT user_id, min(tenant_id) AS tenant_id
    FROM public.sys_user_tenant
    WHERE status = 'ACTIVE'
    GROUP BY user_id
    HAVING count(DISTINCT tenant_id) = 1
) membership
WHERE identity_row.tenant_id IS NULL
  AND identity_row.user_id = membership.user_id;

ALTER TABLE public.sys_user_external_identity
    DROP CONSTRAINT IF EXISTS uq_external_identity_key;

ALTER TABLE public.sys_user_external_identity
    ADD CONSTRAINT sys_user_external_identity_tenant_id_check CHECK (tenant_id > 0),
    ADD CONSTRAINT uq_external_identity_tenant_key UNIQUE (tenant_id, source_code, enterprise_namespace, external_user_uuid);

ALTER TABLE public.auth_external_login_attempt
    ADD COLUMN tenant_id bigint;

UPDATE public.auth_external_login_attempt attempt
SET tenant_id = identity_row.tenant_id,
    version_no = attempt.version_no + 1
FROM public.sys_user_external_identity identity_row
WHERE attempt.tenant_id IS NULL
  AND attempt.external_identity_id = identity_row.id;

ALTER TABLE public.sys_user_external_identity
    ENABLE TRIGGER external_identity_authority_guard,
    ENABLE TRIGGER external_identity_coordinate_guard,
    ENABLE TRIGGER external_identity_maintenance_guard;

ALTER TABLE public.auth_external_login_attempt
    ENABLE TRIGGER external_attempt_authority_guard,
    ENABLE TRIGGER external_login_attempt_guard;

DO $$
DECLARE
    unmapped_identity_count bigint;
    unmapped_attempt_count bigint;
    invalid_identity_tenant_count bigint;
    invalid_attempt_tenant_count bigint;
BEGIN
    SELECT count(*) INTO unmapped_identity_count
    FROM public.sys_user_external_identity
    WHERE tenant_id IS NULL;
    SELECT count(*) INTO unmapped_attempt_count
    FROM public.auth_external_login_attempt
    WHERE tenant_id IS NULL;
    SELECT count(*) INTO invalid_identity_tenant_count
    FROM public.sys_user_external_identity identity_row
    LEFT JOIN public.sys_tenant tenant ON tenant.id = identity_row.tenant_id
    WHERE identity_row.tenant_id IS NOT NULL AND tenant.id IS NULL;
    SELECT count(*) INTO invalid_attempt_tenant_count
    FROM public.auth_external_login_attempt attempt
    LEFT JOIN public.sys_tenant tenant ON tenant.id = attempt.tenant_id
    WHERE attempt.tenant_id IS NOT NULL AND tenant.id IS NULL;
    IF unmapped_identity_count > 0 OR unmapped_attempt_count > 0
            OR invalid_identity_tenant_count > 0 OR invalid_attempt_tenant_count > 0 THEN
        RAISE EXCEPTION USING
            MESSAGE = format('TENANT_MAPPING_REQUIRED identities_unmapped=%s attempts_unmapped=%s identities_invalid=%s attempts_invalid=%s',
                unmapped_identity_count, unmapped_attempt_count,
                invalid_identity_tenant_count, invalid_attempt_tenant_count),
            ERRCODE = '23514';
    END IF;
END $$;

ALTER TABLE public.sys_user_external_identity
    ALTER COLUMN tenant_id SET NOT NULL;

ALTER TABLE public.auth_external_login_attempt
    ALTER COLUMN tenant_id SET NOT NULL;

ALTER TABLE public.auth_external_login_attempt
    ADD CONSTRAINT auth_external_login_attempt_tenant_id_check CHECK (tenant_id > 0);

CREATE INDEX ix_external_attempt_tenant_expiry
    ON public.auth_external_login_attempt (tenant_id, source_app_id, expires_at, id);

CREATE INDEX ix_external_identity_tenant_candidates
    ON public.sys_user_external_identity (tenant_id, source_code, enterprise_namespace, binding_status, id);

CREATE OR REPLACE FUNCTION public.auth_external_login_attempt_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.status IN ('CONSUMED','FAILED') THEN
        RAISE EXCEPTION USING MESSAGE='EXTERNAL_LOGIN_ATTEMPT_TERMINAL',ERRCODE='23514';
    END IF;
    IF ROW(NEW.id,NEW.source_app_id,NEW.tenant_id,NEW.client_code,NEW.source_code,NEW.enterprise_namespace,
        NEW.attempt_code,NEW.challenge_digest,NEW.request_reference,NEW.requested_at)
        IS DISTINCT FROM ROW(OLD.id,OLD.source_app_id,OLD.tenant_id,OLD.client_code,OLD.source_code,OLD.enterprise_namespace,
        OLD.attempt_code,OLD.challenge_digest,OLD.request_reference,OLD.requested_at)
        OR NEW.expires_at>OLD.expires_at OR NEW.version_no<>OLD.version_no+1
        OR (OLD.status='CREATED' AND NEW.status NOT IN ('TOKEN_VERIFIED','FAILED'))
        OR (OLD.status='TOKEN_VERIFIED' AND NEW.status NOT IN ('CONSUMED','FAILED'))
        OR (OLD.status='TOKEN_VERIFIED' AND ROW(NEW.external_identity_id,NEW.verified_user_id,NEW.verified_at,
            NEW.token_expires_at,NEW.exchange_digest,NEW.exchange_expires_at) IS DISTINCT FROM
            ROW(OLD.external_identity_id,OLD.verified_user_id,OLD.verified_at,
            OLD.token_expires_at,OLD.exchange_digest,OLD.exchange_expires_at)) THEN
        RAISE EXCEPTION USING MESSAGE='EXTERNAL_LOGIN_ATTEMPT_TRANSITION_INVALID',ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION public.iam_external_identity_coordinate_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF ROW(NEW.tenant_id,NEW.source_code,NEW.enterprise_namespace,NEW.external_user_uuid)
        IS DISTINCT FROM ROW(OLD.tenant_id,OLD.source_code,OLD.enterprise_namespace,OLD.external_user_uuid) THEN
        RAISE EXCEPTION USING MESSAGE='IAM_EXTERNAL_IDENTITY_COORDINATE_IMMUTABLE',ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

COMMENT ON TABLE public.sys_user_external_identity IS 'Tenant-scoped mutable IAM identity; external coordinates are unique within a tenant.';
COMMENT ON TABLE public.auth_external_login_attempt IS 'Tenant-bound external authentication attempt; anonymous request reference and verified SYS_USER; no tokens';
