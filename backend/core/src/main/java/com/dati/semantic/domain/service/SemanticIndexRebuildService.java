package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.BaseResourcePO;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SemanticIndexRebuildService {

    private static final int BATCH_SIZE = 500;

    private final SubjectDAO subjectDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final TermDAO termDAO;
    private final MetricDAO metricDAO;
    private final ColumnValueDAO columnValueDAO;
    private final SemanticSearchEngine semanticIndexService;
    private final PermissionService permissionService;

    public SemanticIndexRebuildService(SubjectDAO subjectDAO, TableInfoDAO tableInfoDAO, ColumnInfoDAO columnInfoDAO,
                                       TermDAO termDAO, MetricDAO metricDAO, ColumnValueDAO columnValueDAO,
                                       SemanticSearchEngine semanticIndexService,
                                       PermissionService permissionService) {
        this.subjectDAO = subjectDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.termDAO = termDAO;
        this.metricDAO = metricDAO;
        this.columnValueDAO = columnValueDAO;
        this.semanticIndexService = semanticIndexService;
        this.permissionService = permissionService;
    }

    /** Replaces the search index with documents projected from relational metadata. */
    public RebuildResult rebuild() {
        User user = RequestContext.getUser();
        if (user == null) {
            throw new DatiException(ErrorCode.AUTH_TOKEN_REQUIRED);
        }
        if (!permissionService.isAdmin(user.getName())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        return rebuildIndex();
    }

    public RebuildResult rebuildIndex() {
        return writeIndex(true);
    }

    public RebuildResult backfillIndex() {
        return writeIndex(false);
    }

    private synchronized RebuildResult writeIndex(boolean reset) {
        try {
            if (reset) {
                semanticIndexService.reset();
            }
            RebuildResult result = new RebuildResult(
                    writePages(subjectDAO::findAll, rows -> resourceDocuments(rows, SemanticDocumentMapper::fromSubject)),
                    writePages(tableInfoDAO::findAll, rows -> resourceDocuments(rows, SemanticDocumentMapper::fromTable)),
                    writePages(columnInfoDAO::findAll, this::fieldDocuments),
                    writePages(termDAO::findAll, rows -> resourceDocuments(rows, SemanticDocumentMapper::fromTerm)),
                    writePages(columnValueDAO::findAll, this::fieldValueDocuments));
            writePages(metricDAO::findAll, rows -> resourceDocuments(rows, SemanticDocumentMapper::fromMetric));
            log.info("Semantic index rebuild completed: {}", result);
            return result;
        } catch (RuntimeException e) {
            log.error("Semantic index rebuild failed; retry to rewrite all batches", e);
            throw e;
        }
    }

    private <T> long writePages(Function<Pageable, Page<T>> load,
                                Function<List<T>, List<SemanticSearchDocument>> project) {
        Pageable next = PageRequest.of(0, BATCH_SIZE, Sort.by(BasePO.Fields.id));
        long total = 0;
        while (next.isPaged()) {
            Page<T> page = load.apply(next);
            if (page.hasContent()) {
                List<SemanticSearchDocument> docs = project.apply(page.getContent());
                if (!docs.isEmpty()) {
                    semanticIndexService.rebuildBatch(docs);
                    total += docs.size();
                }
            }
            next = page.nextPageable();
        }
        return total;
    }

    private List<SemanticSearchDocument> fieldDocuments(List<ColumnInfoPO> fields) {
        Map<String, TableInfoPO> tables = tablesById(fields.stream().map(ColumnInfoPO::getTableId).toList());
        return fields.stream().filter(SemanticIndexRebuildService::isActive)
                .<SemanticSearchDocument>mapMulti((field, emit) -> {
                    TableInfoPO table = tables.get(field.getTableId());
                    if (table != null) {
                        emit.accept(withCreatedTime(SemanticDocumentMapper.fromField(table, field), field));
                    }
                }).toList();
    }

    private List<SemanticSearchDocument> fieldValueDocuments(List<ColumnValuePO> values) {
        Map<String, ColumnInfoPO> fields = columnInfoDAO.findAllById(
                        values.stream().map(ColumnValuePO::getColumnId).distinct().toList()).stream()
                .filter(field -> isActive(field) && field.isExtractValueEnabled())
                .collect(Collectors.toMap(BasePO::getId, Function.identity()));
        Map<String, TableInfoPO> tables = tablesById(values.stream().map(ColumnValuePO::getTableId).toList());
        return values.stream().<SemanticSearchDocument>mapMulti((value, emit) -> {
            ColumnInfoPO field = fields.get(value.getColumnId());
            TableInfoPO table = tables.get(value.getTableId());
            if (field != null && table != null && table.getId().equals(field.getTableId())
                    && Objects.equals(table.getDataSourceId(), value.getDataSourceId())) {
                emit.accept(withCreatedTime(SemanticDocumentMapper.fromFieldValue(field, value), value));
            }
        }).toList();
    }

    private Map<String, TableInfoPO> tablesById(List<String> ids) {
        return tableInfoDAO.findAllById(ids.stream().filter(Objects::nonNull).distinct().toList()).stream()
                .filter(SemanticIndexRebuildService::isActive)
                .collect(Collectors.toMap(BasePO::getId, Function.identity()));
    }

    private static <T extends BaseResourcePO> List<SemanticSearchDocument> resourceDocuments(
            List<T> rows, Function<T, SemanticSearchDocument> project) {
        return rows.stream().filter(SemanticIndexRebuildService::isActive)
                .map(row -> withCreatedTime(project.apply(row), row)).toList();
    }

    private static boolean isActive(BaseResourcePO resource) {
        return !Boolean.TRUE.equals(resource.getDeleted());
    }

    private static SemanticSearchDocument withCreatedTime(SemanticSearchDocument doc, BasePO source) {
        if (source.getCreatedAt() != null) {
            doc.setCreatedTime(LocalDateTime.ofInstant(source.getCreatedAt(), ZoneOffset.UTC));
        }
        return doc;
    }

    public record RebuildResult(long subjects, long tables, long fields, long terms,
                                @JsonProperty("field_values") long fieldValues) {
    }
}
