alter table semantic_concept add column created_by varchar(64);
alter table semantic_concept add column updated_by varchar(64);
alter table semantic_concept add column created_at timestamp(6) with time zone default current_timestamp(6) not null;
alter table semantic_concept add column updated_at timestamp(6) with time zone default current_timestamp(6) not null;
alter table semantic_concept add column deleted boolean default false;

alter table semantic_concept_relation add column created_by varchar(64);
alter table semantic_concept_relation add column updated_by varchar(64);
alter table semantic_concept_relation add column created_at timestamp(6) with time zone default current_timestamp(6) not null;
alter table semantic_concept_relation add column updated_at timestamp(6) with time zone default current_timestamp(6) not null;
alter table semantic_concept_relation add column deleted boolean default false;
