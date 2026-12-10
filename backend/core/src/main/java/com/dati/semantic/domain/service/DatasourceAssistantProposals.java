package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.MetadataSyncService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.datasource.server.pojo.request.CreateDataSourceRequest;
import com.dati.db.JdbcFailures;
import com.dati.db.JdbcUrl;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.dati.semantic.domain.service.SemanticAssistantProposals.required;
import static com.dati.semantic.domain.service.SemanticAssistantProposals.stringList;

/**
 * Connects a database and brings its tables into the platform. The database password is typed into the
 * confirmation card and arrives as the apply secret, so it never appears in the conversation or the stored draft.
 */
@Service
public class DatasourceAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "datasource_create", "target_id='datasources', payload={name,description,type:MYSQL|POSTGRESQL|MARIADB|"
            + "CLICKHOUSE|DORIS,jdbc_url,username}; the confirmation card asks for the password",
        "tables_import", "target_id=datasource_id, payload={schema,tables:[names from list_remote_tables]}",
        "metadata_sync", "target_id=datasource_id; re-reads the columns of its imported tables");
    /** User info or a credential parameter in a JDBC URL. */
    private static final Pattern URL_CREDENTIAL =
        Pattern.compile("(?i)://[^/@?;]*:[^/@?;]*@|[?;&](?:password|pwd|passwd)=");

    /** A table of the live database and whether it is already imported. */
    record RemoteTable(String name, String comment, boolean imported) {}

    private final DataSourceDAO dataSourceDAO;
    private final TableInfoDAO tableInfoDAO;
    private final DataSourceService dataSourceService;
    private final TableService tableService;
    private final MetadataSyncService metadataSyncService;
    private final PermissionService permissionService;
    private final Validator validator;

    public DatasourceAssistantProposals(DataSourceDAO dataSourceDAO, TableInfoDAO tableInfoDAO,
                                        DataSourceService dataSourceService, TableService tableService,
                                        MetadataSyncService metadataSyncService, PermissionService permissionService,
                                        Validator validator) {
        this.dataSourceDAO = dataSourceDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.dataSourceService = dataSourceService;
        this.tableService = tableService;
        this.metadataSyncService = metadataSyncService;
        this.permissionService = permissionService;
        this.validator = validator;
    }

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    public AssistantSecret secret(String kind) {
        return "datasource_create".equals(kind) ? AssistantSecret.database_password : null;
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        if ("datasource_create".equals(kind)) {
            CreateDataSourceRequest request = connection(payload);
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("name", request.getName());
            spec.put("description", Objects.requireNonNullElse(request.getDescription(), ""));
            spec.put("type", request.getType().name());
            spec.put("jdbc_url", request.getJdbcUrl());
            spec.put("username", request.getUsername());
            return new Proposal(kind, "datasources", request.getName(), "create", "", JsonUtils.toJson(spec), reason,
                "new");
        }
        DataSourcePO dataSource = dataSource(targetId);
        permissionService.requireDataSource(dataSource, Permission.EDIT);
        if ("metadata_sync".equals(kind)) {
            return new Proposal(kind, targetId, dataSource.getName(), "sync", "", dataSource.getName(), reason, "new");
        }
        String schema = required(payload, "schema");
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("schema", schema);
        spec.put("tables", newTables(targetId, schema, stringList(payload.path("tables"))));
        return new Proposal(kind, targetId, dataSource.getName(), "import_tables", "", JsonUtils.toJson(spec), reason,
            version(dataSource));
    }

    @Override
    public Current current(Proposal proposal) {
        if (!"tables_import".equals(proposal.kind())) {
            return null;
        }
        return new Current(version(dataSource(proposal.targetId())), "");
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        switch (proposal.kind()) {
            case "datasource_create" -> {
                CreateDataSourceRequest request = JsonUtils.fromJson(proposal.proposedValue(), CreateDataSourceRequest.class);
                DataSource dataSource = new DataSource();
                dataSource.setName(request.getName());
                dataSource.setDescription(request.getDescription());
                dataSource.setType(request.getType());
                dataSource.setJdbcUrl(request.getJdbcUrl());
                dataSource.setUsername(request.getUsername());
                dataSource.setPassword(secret);
                dataSource.setCreatedBy(RequestContext.currentUserId());
                dataSource.setUpdatedBy(RequestContext.currentUserId());
                return dataSourceService.addDataSource(dataSource);
            }
            case "tables_import" -> {
                JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
                String schema = spec.path("schema").asText();
                tableService.batchAddTables(proposal.targetId(), stringList(spec.path("tables")).stream().map(name -> {
                    AddTableRequest request = new AddTableRequest();
                    request.setSchema(schema);
                    request.setName(name);
                    return request;
                }).toList());
            }
            case "metadata_sync" -> {
                var log = metadataSyncService.syncDataSourceManually(proposal.targetId());
                if ("FAILED".equals(log.getStatus())) {
                    throw new DatiException(ErrorCode.DS_SYNC_FAILED, log.getErrorMessage());
                }
            }
            default -> throw invalid("unsupported kind " + proposal.kind());
        }
        return null;
    }

    /** Schema names of the live database; requires datasource VIEW. */
    List<String> remoteSchemas(String datasourceId) {
        try {
            return dataSourceService.getSchemas(datasourceId);
        } catch (SQLException e) {
            throw new DatiException(ErrorCode.DS_SQL_ERROR, JdbcFailures.conciseMessage(e));
        }
    }

    /** Tables of one schema in the live database; requires datasource VIEW. */
    List<RemoteTable> remoteTables(String datasourceId, String schema) {
        Set<String> imported = tableInfoDAO.findByDataSourceIdAndSchema(datasourceId, schema).stream()
            .map(table -> table.getName().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        try {
            return dataSourceService.getTables(datasourceId, schema).stream()
                .map(table -> new RemoteTable(table.name(), Objects.requireNonNullElse(table.comment(), ""),
                    imported.contains(table.name().toLowerCase(Locale.ROOT))))
                .toList();
        } catch (SQLException e) {
            throw new DatiException(ErrorCode.DS_SQL_ERROR, JdbcFailures.conciseMessage(e));
        }
    }

    /** The requested tables that exist in the schema and are not imported yet. */
    private List<String> newTables(String datasourceId, String schema, List<String> requested) {
        if (requested.isEmpty()) {
            throw invalid("tables is required");
        }
        Map<String, RemoteTable> remote = new LinkedHashMap<>();
        remoteTables(datasourceId, schema).forEach(table -> remote.put(table.name(), table));
        List<String> unknown = new ArrayList<>();
        List<String> fresh = new ArrayList<>();
        for (String name : requested) {
            RemoteTable table = remote.get(name);
            if (table == null) {
                unknown.add(name);
            } else if (!table.imported()) {
                fresh.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw invalid("not in schema " + schema + ": " + String.join(", ", unknown));
        }
        if (fresh.isEmpty()) {
            throw invalid("all requested tables are already imported");
        }
        return fresh;
    }

    /** Reads the payload as the datasource API's create request and checks it without connecting. */
    private CreateDataSourceRequest connection(JsonNode payload) {
        if (!payload.isObject()) {
            throw invalid("payload must be an object");
        }
        if (payload.has("password")) {
            throw invalid("enter the password in the confirmation card");
        }
        CreateDataSourceRequest request;
        try {
            request = JsonUtils.fromJson(JsonUtils.toJson(payload), CreateDataSourceRequest.class);
        } catch (DatiException error) {
            throw invalid("payload must use only the documented datasource fields, with a supported type");
        }
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw invalid(violations.stream().map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted().collect(Collectors.joining("; ")));
        }
        if (URL_CREDENTIAL.matcher(request.getJdbcUrl()).find()) {
            throw invalid("enter the password in the confirmation card, not in jdbc_url");
        }
        JdbcUrl.parse(request.getJdbcUrl(), request.getType());
        return request;
    }

    private DataSourcePO dataSource(String id) {
        return dataSourceDAO.findById(id).orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, id));
    }

    private static String version(DataSourcePO dataSource) {
        return Objects.toString(dataSource.getUpdatedAt());
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
