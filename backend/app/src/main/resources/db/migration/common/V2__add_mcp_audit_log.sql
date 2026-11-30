create table mcp_audit_log (
    id varchar(36) primary key,
    trace_id varchar(64) not null,
    service_id varchar(36),
    subject_id varchar(36),
    principal_type varchar(16) not null,
    principal_id varchar(128),
    channel varchar(24) not null,
    snapshot_version integer,
    tool_name varchar(128),
    generated_sql text,
    duration_ms bigint not null,
    scanned_rows bigint,
    returned_rows bigint,
    truncated boolean not null,
    cache_level varchar(8) not null,
    guardrail_status varchar(64) not null,
    guardrail_reason varchar(512),
    status varchar(16) not null,
    error_code varchar(64),
    created_at timestamp(6) not null
);

create index idx_mcp_audit_service_time on mcp_audit_log (service_id, created_at);
create index idx_mcp_audit_subject_time on mcp_audit_log (subject_id, created_at);
create index idx_mcp_audit_principal_time on mcp_audit_log (principal_id, created_at);
create index idx_mcp_audit_created_at on mcp_audit_log (created_at);
