alter table mcp_service add column access_key varchar(255);
alter table mcp_service add column access_key_rotated_at timestamp(6) with time zone;
alter table mcp_service add column access_key_rotated_by varchar(64);
alter table mcp_service add column ip_allowlist text;
alter table mcp_service add column call_timeout_seconds integer;
