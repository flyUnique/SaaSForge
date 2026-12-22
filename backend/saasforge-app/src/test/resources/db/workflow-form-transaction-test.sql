create table if not exists workflow_form_test_record (
    id bigint primary key,
    tenant_id bigint not null,
    workflow_node_id bigint not null,
    value_text varchar(200) not null,
    unique (tenant_id, workflow_node_id)
);

truncate table workflow_form_test_record;
