import type { IdResponse, PageResponse } from "./types";
import { del, get, post, put } from "./http";

export const cardinalities = ["ONE_TO_ONE", "ONE_TO_MANY", "MANY_TO_ONE", "MANY_TO_MANY"] as const;
export type Cardinality = (typeof cardinalities)[number];

export interface ConceptInput {
  code: string;
  name: string;
  definition: string;
  synonyms: string[];
  table_id: string;
  primary_key_column: string;
  display_column?: string | null;
}

export interface Concept extends ConceptInput {
  id: string;
  subject_id: string;
}

export interface ConceptRelationInput {
  from_concept_id: string;
  to_concept_id: string;
  name: string;
  cardinality: Cardinality;
  definition: string;
  table_relation_id: string;
}

export interface ConceptRelation extends ConceptRelationInput {
  id: string;
  subject_id: string;
}

function subjectPath(subject: string, resource: string, id?: string) {
  const path = `/v1/subjects/${encodeURIComponent(subject)}/${resource}`;
  return id ? `${path}/${encodeURIComponent(id)}` : path;
}

export async function allPages<T>(fetchPage: (page: number) => Promise<PageResponse<T>>) {
  const results: T[] = [];
  for (let page = 1; ; page += 1) {
    const response = await fetchPage(page);
    results.push(...response.data);
    if (page >= response.total_pages || results.length >= response.total || !response.data.length) {
      return results;
    }
  }
}

export function listConcepts(subject: string, page = 1, size = 100, signal?: AbortSignal) {
  return get<PageResponse<Concept>>(subjectPath(subject, "concepts"), { page, size }, signal);
}

export function listConceptRelations(subject: string, page = 1, size = 100, signal?: AbortSignal) {
  return get<PageResponse<ConceptRelation>>(
    subjectPath(subject, "concept-relations"),
    { page, size },
    signal,
  );
}

export function saveConcept(
  subject: string,
  value: ConceptInput,
  id?: string,
  signal?: AbortSignal,
) {
  const path = subjectPath(subject, "concepts", id);
  return id
    ? put<IdResponse, ConceptInput>(path, value, signal)
    : post<IdResponse, ConceptInput>(path, value, signal);
}

export function saveConceptRelation(
  subject: string,
  value: ConceptRelationInput,
  id?: string,
  signal?: AbortSignal,
) {
  const path = subjectPath(subject, "concept-relations", id);
  return id
    ? put<IdResponse, ConceptRelationInput>(path, value, signal)
    : post<IdResponse, ConceptRelationInput>(path, value, signal);
}

export function deleteConcept(subject: string, id: string, signal?: AbortSignal) {
  return del<IdResponse>(subjectPath(subject, "concepts", id), undefined, signal);
}

export function deleteConceptRelation(subject: string, id: string, signal?: AbortSignal) {
  return del<IdResponse>(subjectPath(subject, "concept-relations", id), undefined, signal);
}

export interface OntologyTemplateInfo {
  key: string;
  name: string;
  description: string;
  concept_count: number;
  relation_count: number;
}

export interface OntologyTemplateTableOption {
  table_id: string;
  name: string;
  schema?: string;
}

export interface OntologyTemplateRelationOption {
  id: string;
  name: string;
  fact_table_name?: string;
  dimension_table_name?: string;
  fact_column: string;
  dimension_column: string;
}

export interface OntologyTemplateConceptItem {
  code: string;
  name: string;
  definition: string;
  synonyms: string[];
  table_name: string;
  primary_key_column: string;
  display_column?: string | null;
  status: string;
  table_id?: string | null;
  candidates: OntologyTemplateTableOption[];
}

export interface OntologyTemplateRelationItem {
  from_code: string;
  to_code: string;
  name: string;
  cardinality: Cardinality;
  definition: string;
  status: string;
  table_relation_id?: string | null;
  candidates: OntologyTemplateRelationOption[];
}

export interface OntologyTemplatePreview {
  key: string;
  name: string;
  description: string;
  concepts: OntologyTemplateConceptItem[];
  relations: OntologyTemplateRelationItem[];
}

export interface OntologyTemplateImportRequest {
  concepts: { code: string; table_id?: string | null }[];
  relations: {
    from_code: string;
    to_code: string;
    name: string;
    table_relation_id?: string | null;
  }[];
}

export interface OntologyTemplateImportItem {
  kind: "CONCEPT" | "RELATION";
  code: string;
  name: string;
  status: "CREATED" | "SKIPPED" | "FAILED";
  id?: string | null;
  message?: string | null;
}

export interface OntologyTemplateImportResult {
  items: OntologyTemplateImportItem[];
}

export function listOntologyTemplates(subject: string, signal?: AbortSignal) {
  return get<OntologyTemplateInfo[]>(subjectPath(subject, "ontology/templates"), undefined, signal);
}

export function previewOntologyTemplate(subject: string, key: string, signal?: AbortSignal) {
  return post<OntologyTemplatePreview, Record<string, never>>(
    `${subjectPath(subject, "ontology/templates")}/${encodeURIComponent(key)}/preview`,
    {},
    signal,
  );
}

export function importOntologyTemplate(
  subject: string,
  key: string,
  body: OntologyTemplateImportRequest,
  signal?: AbortSignal,
) {
  return post<OntologyTemplateImportResult, OntologyTemplateImportRequest>(
    `${subjectPath(subject, "ontology/templates")}/${encodeURIComponent(key)}/import`,
    body,
    signal,
  );
}
