alter table users add column role varchar(16) not null default 'USER';
alter table users add column status varchar(16) not null default 'ACTIVE';
alter table users add column credential_version integer not null default 0;
alter table users add column must_change_password boolean not null default false;
alter table users add column failed_login_count integer not null default 0;
alter table users add column locked_until timestamp(6) with time zone;
alter table users add column last_login_at timestamp(6) with time zone;

alter table mcp_service_snapshot add column change_summary text;

create table user_group (
    id varchar(36) not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    created_by varchar(64),
    updated_by varchar(64),
    name varchar(64) not null,
    description varchar(256),
    primary key (id),
    constraint uk_user_group_name unique (name)
);

create table user_group_member (
    id varchar(36) not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    created_by varchar(64),
    updated_by varchar(64),
    group_id varchar(36) not null,
    user_id varchar(36) not null,
    primary key (id),
    constraint uk_user_group_member unique (group_id, user_id)
);
create index idx_user_group_member_user on user_group_member (user_id);

create table login_log (
    id varchar(36) not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    created_by varchar(64),
    updated_by varchar(64),
    login_name varchar(64) not null,
    user_id varchar(36),
    result varchar(16) not null,
    client_ip varchar(45),
    peer_ip varchar(45),
    user_agent varchar(512),
    primary key (id)
);
create index idx_login_log_created on login_log (created_at);
create index idx_login_log_login_name_created on login_log (login_name, created_at);

create table admin_audit_log (
    id varchar(36) not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    created_by varchar(64),
    updated_by varchar(64),
    target_type varchar(32) not null,
    target_id varchar(64),
    target_key varchar(256),
    action varchar(32) not null,
    old_value text,
    new_value text,
    operator_id varchar(64),
    operator_name varchar(64),
    client_ip varchar(45),
    peer_ip varchar(45),
    primary key (id)
);
create index idx_admin_audit_log_created on admin_audit_log (created_at);
create index idx_admin_audit_log_target on admin_audit_log (target_type, target_id);

insert into admin_audit_log (id, created_at, updated_at, created_by, updated_by, target_type, target_id,
                             target_key, action, old_value, new_value, operator_id, operator_name)
select id, created_at, updated_at, created_by, updated_by, target_type, target_id,
       target_key, action, old_value, new_value, operator_id, operator_name
from row_permission_audit_log;

insert into user_attribute_def (id, created_at, updated_at, attribute_key, display_name, attribute_type, description)
select '00000000-0000-0000-0000-000000000001', current_timestamp, current_timestamp, 'org', '组织', 'STRING', '组织'
where not exists (select 1 from user_attribute_def where attribute_key = 'org');
insert into user_attribute_def (id, created_at, updated_at, attribute_key, display_name, attribute_type, description)
select '00000000-0000-0000-0000-000000000002', current_timestamp, current_timestamp, 'dept', '部门', 'STRING', '部门'
where not exists (select 1 from user_attribute_def where attribute_key = 'dept');
