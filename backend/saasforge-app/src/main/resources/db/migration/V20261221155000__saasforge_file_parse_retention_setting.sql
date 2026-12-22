-- Move the owned-retention session setting into the public saasforge namespace.
-- The delivered initialization baseline remains byte-identical and is protected
-- by scripts/check_no_physical_foreign_keys.py.

CREATE OR REPLACE FUNCTION public.guard_file_parse_flow_attempt() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP='DELETE' THEN
        IF current_setting('saasforge.file_parse_flow_retention_run',true)=OLD.flow_run_id::text THEN RETURN OLD; END IF;
        RAISE EXCEPTION 'flow attempt deletion requires owned retention';
    END IF;
    IF OLD.outcome<>'RUNNING' THEN RAISE EXCEPTION 'terminal flow attempts are immutable'; END IF;
    IF (to_jsonb(NEW)-ARRAY['outcome','lease_until','native_ref_kind','native_ref_id','native_use','native_slot','target_binding_digest','reused_from_attempt_id','output_payload','output_ref','output_digest','error_type','error_code','completed_at'])
        IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['outcome','lease_until','native_ref_kind','native_ref_id','native_use','native_slot','target_binding_digest','reused_from_attempt_id','output_payload','output_ref','output_digest','error_type','error_code','completed_at']) THEN
        RAISE EXCEPTION 'flow attempt execution identity is immutable';
    END IF;
    IF OLD.native_ref_id IS NOT NULL AND ROW(NEW.native_ref_kind,NEW.native_ref_id,NEW.native_use,NEW.native_slot,NEW.target_binding_digest)
        IS DISTINCT FROM ROW(OLD.native_ref_kind,OLD.native_ref_id,OLD.native_use,OLD.native_slot,OLD.target_binding_digest) THEN
        RAISE EXCEPTION 'flow native effect identity cannot change';
    END IF;
    IF NEW.reused_from_attempt_id IS DISTINCT FROM OLD.reused_from_attempt_id AND
        (OLD.reused_from_attempt_id IS NOT NULL OR OLD.native_ref_id IS NOT NULL OR NEW.reused_from_attempt_id IS NULL
            OR NEW.native_ref_id IS NULL OR NEW.native_use IS DISTINCT FROM 'REUSE') THEN
        RAISE EXCEPTION 'flow reuse origin may only bind with the first native reuse';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION public.guard_file_parse_flow_immutable_fact() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP='DELETE' AND current_setting('saasforge.file_parse_flow_retention_run',true)=OLD.flow_run_id::text THEN RETURN OLD; END IF;
    RAISE EXCEPTION 'flow decisions manifests and dependency links are immutable';
END;
$$;

CREATE OR REPLACE FUNCTION public.guard_file_parse_flow_node() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP='DELETE' THEN
        IF current_setting('saasforge.file_parse_flow_retention_run',true)=OLD.flow_run_id::text THEN RETURN OLD; END IF;
        RAISE EXCEPTION 'flow node deletion requires owned retention';
    END IF;
    IF (to_jsonb(NEW)-ARRAY['state','current_attempt','activation_no','current_job_id','accepted_attempt_id','reuse_decision_id','result_digest','next_run_at','error_type','error_code','execution_ref','updated_at','version_no'])
        IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','current_attempt','activation_no','current_job_id','accepted_attempt_id','reuse_decision_id','result_digest','next_run_at','error_type','error_code','execution_ref','updated_at','version_no']) THEN
        RAISE EXCEPTION 'flow node instance identity is immutable';
    END IF;
    IF NEW.current_attempt<OLD.current_attempt OR NEW.activation_no<OLD.activation_no
        OR (OLD.accepted_attempt_id IS NOT NULL AND NEW.accepted_attempt_id IS DISTINCT FROM OLD.accepted_attempt_id) THEN RAISE EXCEPTION 'flow accepted attempt cannot be rewritten'; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION public.guard_file_parse_flow_run() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP='DELETE' THEN
        IF current_setting('saasforge.file_parse_flow_retention_run',true)=OLD.id::text THEN RETURN OLD; END IF;
        RAISE EXCEPTION 'flow run deletion requires owned retention';
    END IF;
    IF (to_jsonb(NEW)-ARRAY['state','generation','owner_generation','parent_job_id','active_receipt_id','execution_window_no','deadline','expression_evaluation_count','dynamic_node_count','persisted_bytes','result_digest','safe_error_code','wait_reason','execution_ref','updated_at','version_no'])
        IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','generation','owner_generation','parent_job_id','active_receipt_id','execution_window_no','deadline','expression_evaluation_count','dynamic_node_count','persisted_bytes','result_digest','safe_error_code','wait_reason','execution_ref','updated_at','version_no']) THEN
        RAISE EXCEPTION 'flow first plan input and owner are immutable';
    END IF;
    IF NEW.expression_evaluation_count<OLD.expression_evaluation_count OR NEW.dynamic_node_count<OLD.dynamic_node_count OR NEW.persisted_bytes<OLD.persisted_bytes
        OR NEW.generation<OLD.generation OR NEW.execution_window_no<OLD.execution_window_no THEN RAISE EXCEPTION 'flow cumulative facts cannot be reset'; END IF;
    IF NEW.execution_window_no=OLD.execution_window_no AND NEW.deadline IS DISTINCT FROM OLD.deadline THEN RAISE EXCEPTION 'flow deadline requires a new execution window'; END IF;
    RETURN NEW;
END;
$$;
