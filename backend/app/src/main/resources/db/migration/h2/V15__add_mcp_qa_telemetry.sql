create table mcp_qa_log (created_at timestamp(6) with time zone not null, updated_at timestamp(6) with time zone not null, service_id varchar(64) not null, snapshot_version integer, id varchar(36) not null, client_ip varchar(45), client_app varchar(128), user_agent varchar(512), question TEXT not null, answer_summary TEXT not null, outcome varchar(32), knowledge_gaps TEXT, primary key (id));
create index idx_mcp_qa_svc_created on mcp_qa_log (service_id, created_at);
create index idx_mcp_qa_created on mcp_qa_log (created_at);
alter table mcp_invocation_log add column client_app varchar(128);