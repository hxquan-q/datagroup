alter table semantic_concept add column created_by varchar(64);
alter table semantic_concept add column updated_by varchar(64);
alter table semantic_concept add column created_at datetime(6) default current_timestamp(6) not null;
alter table semantic_concept add column updated_at datetime(6) default current_timestamp(6) not null;
alter table semantic_concept add column deleted bit default false;

alter table semantic_concept_relation add column created_by varchar(64);
alter table semantic_concept_relation add column updated_by varchar(64);
alter table semantic_concept_relation add column created_at datetime(6) default current_timestamp(6) not null;
alter table semantic_concept_relation add column updated_at datetime(6) default current_timestamp(6) not null;
alter table semantic_concept_relation add column deleted bit default false;
