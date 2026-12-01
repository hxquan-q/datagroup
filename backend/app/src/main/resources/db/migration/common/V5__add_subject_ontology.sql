create table semantic_concept (
    id varchar(36) primary key,
    subject_id varchar(64) not null,
    code varchar(128) not null,
    name varchar(64) not null,
    definition varchar(1024) not null,
    synonyms json not null,
    subject_table_id varchar(36) not null,
    primary_key_column varchar(128) not null,
    display_column varchar(128),
    constraint uk_semantic_concept_subject_code unique (subject_id, code),
    foreign key (subject_table_id) references subject_table(id) on delete cascade
);

create table semantic_concept_relation (
    id varchar(36) primary key,
    subject_id varchar(64) not null,
    from_concept_id varchar(36) not null,
    to_concept_id varchar(36) not null,
    name varchar(64) not null,
    cardinality varchar(32) not null,
    definition varchar(1024) not null,
    table_relation_id varchar(36) not null,
    foreign key (from_concept_id) references semantic_concept(id) on delete cascade,
    foreign key (to_concept_id) references semantic_concept(id) on delete cascade,
    foreign key (table_relation_id) references table_relation(id) on delete cascade
);

create index idx_concept_subject_table on semantic_concept(subject_table_id);
create index idx_concept_relation_subject on semantic_concept_relation(subject_id);
create index idx_concept_relation_from on semantic_concept_relation(from_concept_id);
create index idx_concept_relation_to on semantic_concept_relation(to_concept_id);
create index idx_concept_relation_table on semantic_concept_relation(table_relation_id);

alter table metric add column concept_id varchar(36);
alter table metric add constraint fk_metric_owning_concept foreign key (concept_id) references semantic_concept(id) on delete set null;
create index idx_metric_concept on metric(concept_id);
