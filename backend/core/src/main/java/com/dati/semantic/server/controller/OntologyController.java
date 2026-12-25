package com.dati.semantic.server.controller;

import com.dati.base.RequestContext;
import com.dati.base.pojo.IdResponse;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.config.Interceptor.OpenToUsers;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import com.dati.semantic.domain.service.OntologyService;
import com.dati.semantic.domain.service.OntologyTemplateService;
import com.dati.semantic.domain.service.OntologyTemplateService.ImportRequest;
import com.dati.semantic.domain.service.OntologyTemplateService.ImportResult;
import com.dati.semantic.domain.service.OntologyTemplateService.TemplateInfo;
import com.dati.semantic.domain.service.OntologyTemplateService.TemplatePreview;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/subjects/{subjectId}")
public class OntologyController {
    private final OntologyService service;
    private final OntologyTemplateService templates;

    @OpenToUsers
    @GetMapping("/concepts")
    public PageResponse<Concept> listConcepts(@PathVariable String subjectId, @Valid PageReq page) {
        return PageResponse.of(service.listConcepts(subjectId, page.toPageRequest().withSort(Sort.by("code", "id"))));
    }

    @OpenToUsers
    @GetMapping("/concepts/{id}")
    public Concept getConcept(@PathVariable String subjectId, @PathVariable String id) {
        return service.getConcept(subjectId, id);
    }

    @PostMapping("/concepts")
    public IdResponse createConcept(@PathVariable String subjectId, @Valid @RequestBody ConceptRequest request) {
        return new IdResponse(service.createConcept(subjectId, request.toConcept(true)).id());
    }

    @PutMapping("/concepts/{id}")
    public IdResponse updateConcept(@PathVariable String subjectId, @PathVariable String id,
                                    @Valid @RequestBody ConceptRequest request) {
        service.updateConcept(subjectId, id, request.toConcept(false));
        return new IdResponse(id);
    }

    @DeleteMapping("/concepts/{id}")
    public IdResponse deleteConcept(@PathVariable String subjectId, @PathVariable String id) {
        service.deleteConcept(subjectId, id);
        return new IdResponse(id);
    }

    @OpenToUsers
    @GetMapping("/concept-relations")
    public PageResponse<ConceptRelation> listConceptRelations(@PathVariable String subjectId, @Valid PageReq page) {
        return PageResponse.of(service.listRelations(subjectId, page.toPageRequest().withSort(Sort.by("name", "id"))));
    }

    @OpenToUsers
    @GetMapping("/concept-relations/{id}")
    public ConceptRelation getConceptRelation(@PathVariable String subjectId, @PathVariable String id) {
        return service.getRelation(subjectId, id);
    }

    @PostMapping("/concept-relations")
    public IdResponse createConceptRelation(@PathVariable String subjectId, @Valid @RequestBody ConceptRelationRequest request) {
        return new IdResponse(service.createRelation(subjectId, request.toRelation(true)).id());
    }

    @PutMapping("/concept-relations/{id}")
    public IdResponse updateConceptRelation(@PathVariable String subjectId, @PathVariable String id,
                                            @Valid @RequestBody ConceptRelationRequest request) {
        service.updateRelation(subjectId, id, request.toRelation(false));
        return new IdResponse(id);
    }

    @DeleteMapping("/concept-relations/{id}")
    public IdResponse deleteConceptRelation(@PathVariable String subjectId, @PathVariable String id) {
        service.deleteRelation(subjectId, id);
        return new IdResponse(id);
    }

    @GetMapping("/ontology/templates")
    public List<TemplateInfo> listOntologyTemplates(@PathVariable String subjectId) {
        return templates.listTemplates(subjectId);
    }

    @PostMapping("/ontology/templates/{key}/preview")
    public TemplatePreview previewOntologyTemplate(@PathVariable String subjectId, @PathVariable String key) {
        return templates.preview(subjectId, key);
    }

    @PostMapping("/ontology/templates/{key}/import")
    public ImportResult importOntologyTemplate(@PathVariable String subjectId, @PathVariable String key,
                                               @Valid @RequestBody ImportRequest request) {
        return templates.importTemplate(subjectId, key, request);
    }

    public record ConceptRequest(@NotBlank @Pattern(regexp = "[a-z][a-z0-9_]{0,127}") String code,
                                 @NotBlank @Size(max = 64) String name,
                                 @NotBlank @Size(max = 1024) String definition,
                                 @Size(max = 100) List<@NotBlank @Size(max = 128) String> synonyms,
                                 @NotBlank @Size(max = 64) String tableId,
                                 @NotBlank @Size(max = 128) String primaryKeyColumn,
                                 @Size(max = 128) String displayColumn) {
        private Concept toConcept(boolean creating) {
            String actor = RequestContext.currentUserId();
            return new Concept(null, null, code, name, definition, synonyms, tableId, primaryKeyColumn, displayColumn,
                creating ? actor : null, actor);
        }
    }

    public record ConceptRelationRequest(@NotBlank @Size(max = 36) String fromConceptId,
                                         @NotBlank @Size(max = 36) String toConceptId,
                                         @NotBlank @Size(max = 64) String name,
                                         @NotNull Cardinality cardinality,
                                         @NotBlank @Size(max = 1024) String definition,
                                         @NotBlank @Size(max = 36) String tableRelationId) {
        private ConceptRelation toRelation(boolean creating) {
            String actor = RequestContext.currentUserId();
            return new ConceptRelation(null, null, fromConceptId, toConceptId, name, cardinality, definition, tableRelationId,
                creating ? actor : null, actor);
        }
    }
}
