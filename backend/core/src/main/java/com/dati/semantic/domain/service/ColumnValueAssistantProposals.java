package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Curates column values and business synonyms via the platform assistant.
 * Writes always go through {@link ColumnValueService#saveValues} under DATA_SOURCE EDIT permission and lock the
 * parent column row to prevent concurrent duplicate inserts.
 */
@Service
public class ColumnValueAssistantProposals implements AssistantProposalHandler {

    private static final String KIND = "column_value_upsert";

    private final ColumnInfoDAO columnInfoDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnValueDAO columnValueDAO;
    private final ColumnValueService columnValueService;
    private final PermissionService permissionService;

    public ColumnValueAssistantProposals(ColumnInfoDAO columnInfoDAO,
                                         TableInfoDAO tableInfoDAO,
                                         ColumnValueDAO columnValueDAO,
                                         ColumnValueService columnValueService,
                                         PermissionService permissionService) {
        this.columnInfoDAO = columnInfoDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnValueDAO = columnValueDAO;
        this.columnValueService = columnValueService;
        this.permissionService = permissionService;
    }

    @Override
    public Set<String> kinds() {
        return Set.of(KIND);
    }

    @Override
    public String describe(String kind) {
        return "target_id=column_id, payload={value, synonyms:[...]} to create or update a curated column value and its business meanings";
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        ColumnInfoPO column = columnInfoDAO.findById(targetId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, targetId));
        TableInfoPO table = tableInfoDAO.findById(column.getTableId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, column.getTableId()));
        permissionService.requireDataSource(table.getDataSourceId(), Permission.EDIT);

        String value = payload.path("value").asText("").trim();
        if (value.isEmpty()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "value must not be blank");
        }
        List<String> synonyms = parseSynonyms(payload.path("synonyms"));
        List<ColumnValuePO> existingRows = columnValueDAO.findByColumnId(column.getId());
        ColumnValuePO matched = findUniqueValue(existingRows, value);

        Map<String, Object> currentSpec = new LinkedHashMap<>();
        currentSpec.put("value", value);
        currentSpec.put("synonyms", matched == null || matched.getSynonyms() == null ? List.of() : matched.getSynonyms());

        Map<String, Object> nextSpec = new LinkedHashMap<>();
        nextSpec.put("value", value);
        nextSpec.put("synonyms", synonyms);

        String fp = ColumnValueService.valuesFingerprint(existingRows);
        return new Proposal(KIND, column.getId(), table.getName() + "." + column.getName(),
                "column_value", JsonUtils.toJson(currentSpec), JsonUtils.toJson(nextSpec), reason, fp);
    }

    @Override
    public Current current(Proposal proposal) {
        ColumnInfoPO column = columnInfoDAO.lockById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, proposal.targetId()));
        TableInfoPO table = tableInfoDAO.findById(column.getTableId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, column.getTableId()));
        permissionService.requireDataSource(table.getDataSourceId(), Permission.EDIT);

        JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
        String value = spec.path("value").asText("");
        List<ColumnValuePO> existingRows = columnValueDAO.findByColumnId(column.getId());
        ColumnValuePO matched = findUniqueValue(existingRows, value);
        Map<String, Object> currentSpec = new LinkedHashMap<>();
        currentSpec.put("value", value);
        currentSpec.put("synonyms", matched == null || matched.getSynonyms() == null ? List.of() : matched.getSynonyms());
        return new Current(ColumnValueService.valuesFingerprint(existingRows), JsonUtils.toJson(currentSpec));
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        ColumnInfoPO column = columnInfoDAO.lockById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, proposal.targetId()));
        TableInfoPO table = tableInfoDAO.findById(column.getTableId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, column.getTableId()));
        JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
        String value = spec.path("value").asText("").trim();
        List<String> synonyms = parseSynonyms(spec.path("synonyms"));

        List<ColumnValuePO> existingRows = columnValueDAO.findByColumnId(column.getId());
        ColumnValuePO matched = findUniqueValue(existingRows, value);

        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        if (matched != null) {
            item.setId(matched.getId());
        }
        item.setValue(value);
        item.setSynonyms(new ArrayList<>(synonyms));
        columnValueService.saveValues(table.getDataSourceId(), table.getId(), column.getId(), List.of(item), null);
        return column.getId();
    }

    private static ColumnValuePO findUniqueValue(List<ColumnValuePO> existingRows, String value) {
        List<ColumnValuePO> matches = existingRows.stream()
                .filter(v -> value.equals(v.getValue()))
                .toList();
        if (matches.size() > 1) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT,
                    "ambiguous duplicate column value '" + value + "' (" + matches.size()
                            + " rows exist); deduplicate in data source column values first");
        }
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static List<String> parseSynonyms(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        if (node.isArray()) {
            List<String> result = new ArrayList<>();
            for (JsonNode item : node) {
                String text = item.asText("").trim();
                if (!text.isEmpty() && !result.contains(text)) {
                    result.add(text);
                }
            }
            return result;
        }
        if (node.isTextual()) {
            return CatalogFieldProposals.splitAliases(node.asText(""));
        }
        throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "synonyms must be an array of strings");
    }
}
