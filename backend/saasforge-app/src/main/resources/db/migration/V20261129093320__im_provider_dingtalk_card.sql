-- Technical delivery process. The original dispatch and the reserved operation identify execution.
-- No reply bodies, provider credentials or synthetic actor IDs are stored.
CREATE TABLE im_provider_dingtalk_card (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    dispatch_id bigint NOT NULL CHECK (dispatch_id > 0),
    run_id bigint NOT NULL CHECK (run_id > 0),
    conversation_id bigint NOT NULL CHECK (conversation_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    channel_version bigint NOT NULL CHECK (channel_version >= 0),
    secret_generation bigint NOT NULL CHECK (secret_generation > 0),
    track_id uuid NOT NULL UNIQUE,
    state varchar(16) NOT NULL CHECK (state IN ('NEW','ACTIVE','FALLBACK','FINALIZED','FAILED','UNKNOWN')),
    receipt varchar(512),
    result_code varchar(128),
    last_projection varchar(64),
    attempt_id uuid,
    operation varchar(8) CHECK (operation IN ('CREATE','UPDATE','FINAL')),
    lease_until timestamptz,
    wire_started boolean NOT NULL DEFAULT false,
    expires_at timestamptz NOT NULL,
    due_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, source_app_id, dispatch_id),
    CHECK ((attempt_id IS NULL) = (operation IS NULL)),
    CHECK (attempt_id IS NOT NULL OR (lease_until IS NULL AND NOT wire_started)),
    CHECK (lease_until IS NOT NULL OR state = 'UNKNOWN' OR attempt_id IS NULL)
);

CREATE INDEX idx_im_dingtalk_card_due
    ON im_provider_dingtalk_card (tenant_id, source_app_id, due_at, dispatch_id)
    WHERE state IN ('NEW','ACTIVE');

CREATE INDEX idx_im_event_dingtalk_card_delta
    ON im_event (tenant_id, source_app_id, conversation_id, run_id, cursor DESC)
    WHERE kind = 'STREAM_DELTA';
