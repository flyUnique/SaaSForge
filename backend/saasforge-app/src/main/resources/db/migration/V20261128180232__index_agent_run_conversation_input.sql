-- agent_run is a technical execution record. This index supports scoped conversation reads.
create index idx_agent_run_conversation_input
    on agent_run (tenant_id, source_app_id, thread_id, input_message_id, id desc);
