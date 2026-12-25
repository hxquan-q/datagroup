alter table mcp_invocation_log add column peer_ip varchar(45);
alter table mcp_invocation_log add column client_version varchar(64);
alter table mcp_qa_log add column peer_ip varchar(45);
alter table mcp_qa_log add column client_version varchar(64);
alter table mcp_audit_log add column client_ip varchar(45);
alter table mcp_audit_log add column peer_ip varchar(45);

alter table mcp_invocation_log alter column tool_name set data type varchar(128);
alter table mcp_usage_daily_stat alter column tool_name set data type varchar(128);
