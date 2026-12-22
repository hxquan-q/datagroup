alter table mcp_qa_log add column triage_status varchar(16) not null default 'NONE';
alter table mcp_qa_log add column resolution_mode varchar(32);
alter table mcp_qa_log add column resolved_in_version integer;
alter table mcp_qa_log add column verified_in_version integer;
alter table mcp_qa_log add column triage_reason varchar(512);
alter table mcp_qa_log add column triaged_by varchar(64);
alter table mcp_qa_log add column triaged_at timestamp(6) with time zone;
alter table mcp_qa_log add column source_type varchar(32) not null default 'MCP_CLIENT';
alter table mcp_qa_log add column source_category varchar(128);
alter table mcp_qa_log add column source_message_id varchar(36);
alter table mcp_qa_log add column resolution_evidence TEXT;

update mcp_qa_log
set triage_status = 'OPEN'
where (knowledge_gaps is not null and trim(knowledge_gaps) <> '')
   or (outcome is not null and outcome <> 'answered');

create index idx_mcp_qa_svc_status on mcp_qa_log (service_id, triage_status, created_at);
create unique index uk_mcp_qa_source_msg on mcp_qa_log (source_message_id) where source_message_id is not null;

create table semantic_change_fact (
    id varchar(36) primary key,
    object_type varchar(32) not null,
    object_id varchar(64) not null,
    datasource_id varchar(64),
    subject_id varchar(64),
    before_ref varchar(128),
    after_ref varchar(128) not null,
    changed_at timestamp(6) with time zone not null,
    index_sync_status varchar(24) not null,
    index_sync_error varchar(512)
);
create index idx_sem_fact_obj_time on semantic_change_fact (object_type, object_id, changed_at);
create index idx_sem_fact_ds_sync on semantic_change_fact (datasource_id, index_sync_status);
