# Backend Coding Conventions

## Package Structure (DDD)

Each module follows this structure:
```
com.dati.<module>/
├── domain/
│   ├── model/          # Domain entities (extends BaseResource)
│   └── service/        # Business logic
├── repository/
│   ├── dao/            # JPA Repositories
│   ├── po/             # Persistence Objects (extends BasePO; use BaseResourcePO for business entities)
│   └── mapper/         # PO ↔ Model conversion (static methods)
└── server/
    ├── controller/     # REST controllers (base path /v1/...)
    ├── pojo/           # Request/Response VO
    └── assembler/      # Model ↔ VO conversion
```

## Layer Responsibilities

### Mapper (repository/mapper/)

PO (Persistence Object) ↔ Domain Model conversion:
- Static methods only, stateless
- Public API: `toPO(Model)` → new PO, `toModel(PO)` → Model
- `copyProperties()` is **private** — used internally by `toPO()` only, never called from Service
- Uses `MapperUtils.copyBaseResourceInfo()` to copy all fields including audit fields (`createdBy`, `updatedBy`) from Model to PO
- Handles encryption/decryption (e.g., `EncryptionUtils.encrypt()` for passwords)
- Example: `SubjectMapper.toPO(subject)`, `DSMapper.toDataSource()`

```java
// Pattern: toPO copies everything including audit fields set by Controller
public static SubjectPO toPO(Subject subject) {
    SubjectPO po = new SubjectPO();
    MapperUtils.copyBaseResourceInfo(subject, po);  // name, description, createdBy, updatedBy
    po.setDatasourceId(subject.getDatasourceId());
    po.setAliases(subject.getAliases());
    return po;
}
```

### Assembler (server/assembler/)

Domain Model ↔ VO conversion + user info enrichment:
- Spring `@Component`, extends `BaseAssembler`
- Internal `mapFields(model)` — pure field copy, no enrichment
- `toVO(model)` — single item: `mapFields` + `fillUserInfo`
- `toPageResponse(Page<model>)` — list: batch `mapFields` + batch `fillUserInfo` → `PageResponse<VO>`
- `fillUsersFromRequest(model)` / `fillUpdateUserFromRequest(model)` — set `createdBy`/`updatedBy` from current user (called **by Controller** before passing to Service)

```java
// Internal — pure mapping
private DatasourceVO mapFields(DataSource ds) { ... }

// Public — single item with user names
public DatasourceVO toDatasourceVO(DataSource ds) {
    DatasourceVO vo = mapFields(ds);
    super.fillUserInfo(List.of(vo));
    return vo;
}

// Public — page with batch user name lookup (1 DB query for all rows)
public PageResponse<DatasourceVO> toPageResponse(Page<DataSource> page) {
    List<DatasourceVO> vos = page.getContent().stream().map(this::mapFields).toList();
    super.fillUserInfo(vos);
    return PageResponse.of(new PageImpl<>(vos, page.getPageable(), page.getTotalElements()));
}
```

## Service Layer Patterns

### Audit Field Flow (all modules must follow)

Audit fields (`createdBy`, `updatedBy`) flow from Controller → Model → Mapper → PO:

```
Controller:  build Model → fillUsersFromRequest(model)     // sets createdBy, updatedBy
             service.createSubject(model)
Service:     SubjectMapper.toPO(model)                      // copies all fields to PO
             dao.save(po)
```

- **Controller** is responsible for setting audit fields via `assembler.fillUsersFromRequest(model)` before passing to Service
- **Mapper.toPO()** uses `MapperUtils.copyBaseResourceInfo()` which copies `createdBy`/`updatedBy` along with other base fields
- **Service** never calls `RequestContext.getUser()` — audit fields come from the Model passed in

### Create

Convert Domain Model → PO via Mapper, then save:

```java
SubjectPO po = SubjectMapper.toPO(subject);  // copies all fields including createdBy/updatedBy
po = subjectDAO.save(po);
return po.getId();
```

### Update (Pattern A — project standard)

**Fetch existing PO → set fields directly on PO → save.** Do NOT call `Mapper.copyProperties()` for updates.

```java
public void updateCustomTool(McpCustomTool tool) {
    McpCustomToolPO po = customToolDAO
        .findByServiceIdAndId(tool.getServiceId(), tool.getId())
        .orElseThrow(() -> new DatiException(ErrorCode.MS_TOOL_NOT_FOUND, tool.getId()));

    // Validation before mutation
    if (tool.getName() != null) {
        validateToolName(tool.getName());
        // uniqueness check...
        po.setName(tool.getName());
    }
    if (tool.getDescription() != null) {
        po.setDescription(tool.getDescription());
    }
    po.setEnabled(tool.isEnabled());
    if (tool.getConfig() != null) {
        // config-specific validation
        po.setConfig(JsonUtils.toJson(tool.getConfig()));
    }

    customToolDAO.save(po);
}
```

Key principles:
- **Do not call `Mapper.copyProperties()` from Service** — `copyProperties` is a private helper inside `toPO()` only, used for full-model conversion during create, not for partial-update merging.
- **Controller is responsible for constructing a complete Domain Model** before passing to Service, including `id` and `serviceId` populated from path variables.
- Service signature for update takes only the Domain Model (e.g., `updateCustomTool(McpCustomTool tool)`), not separate path-variable params.
- Each field is set explicitly with its own validation context, making the update logic transparent and avoiding silent null-overwrites.

### Delete

Fetch PO by id, then delete:

```java
McpCustomToolPO po = customToolDAO
    .findByServiceIdAndId(serviceId, toolId)
    .orElseThrow(() -> new DatiException(ErrorCode.MS_TOOL_NOT_FOUND, toolId));
customToolDAO.delete(po);
```

## Base Classes & Utilities

### Entity Base Classes

**`BasePO`** — All POs extend this. Contains audit fields (`id`, `createdBy`, `createdAt`, `updatedBy`, `updatedAt`). Join tables may use it directly.

**`BaseResourcePO extends BasePO`** — For business resource entities. Adds `name`, `description`, `deleted`.

**`BaseResource`** — Domain model base. Mirrors `BaseResourcePO` fields.

**`BaseResourceVO extends BaseResource`** — Response base. Adds `createdUserName`, `updatedUserName` (filled by assembler).

### Response Wrappers

- **`IdResponse`**: Mutation response (`{ id: string }`)
- **`PageResponse<T>`**: Paginated list response (`{ data, total, page, size, total_pages }`)
- **`PageReq`**: Pagination request. Fields: `page` (default 1), `size` (default 10). Methods: `toPageRequest()` returns Spring `PageRequest`

### Common Utilities

- **`MapperUtils`**: Static helpers for copying base fields between `BaseResource` and `BaseResourcePO`
- **`BaseAssembler`**: Base class for assemblers. Provides `copyBaseInfo()`, `fillUsersFromRequest()`, `fillUpdateUserFromRequest()`, `fillUserInfo()`
- **`RequestContext`**: Thread-local context holder for current user. Use `RequestContext.getUser()`
- **`EncryptionUtils`**: AES-GCM encryption/decryption for stored credentials, keyed from `DATI_ENCRYPTION_KEY` or `DATI_ENCRYPTION_KEY_FILE`
- **`DatiException`**: Business exception with structured error codes. Supports parameterized `{0}`-style templates.

**`ErrorCode`**: Enum defining all error codes with fixed prefixes:
  - `CM` (Common): Generic errors — e.g. `CM001` (400), `CM002` (404), `CM003` (500), `CM004` (405)
  - `DS` (DataSource): Data source module — e.g. `DS001` (connection failed), `DS002` (not found)
  - `SM` (Semantic): Semantic module — e.g. `SM001` (subject not found), `SM002` (term not found)
  - `MS` (MCP Service): MCP service & tool errors — e.g. `MS001` (service not found), `MS002` (tool not found)
  - `AUTH` (Authentication): Auth & API key errors — e.g. `AUTH001` (login failed), `AUTH002` (token invalid)
  - `PM` (Permission): Access control errors — e.g. `PM001` (permission denied)
  - `VAL` (Validation): Input validation — e.g. `VAL002` (field required)
  - Template messages use `{0}`, `{1}` placeholders (rendered by `ErrorMessages.format`)
  - Chinese messages live in `ErrorCodeMessages_zh_CN.properties`; every new code needs an entry with the same placeholders as the English template
  - `ErrorResponse` resolves messages from the request `Accept-Language`; `DatiException.getMessage()` stays English for logs

**`ErrorResponse`**: Standard error response body `{ code, message, timestamp }`

**`GlobalExceptionHandler`**: `@RestControllerAdvice` that automatically converts exceptions to `ErrorResponse` with proper HTTP status codes

### Common Package (`com.dati.common`)

- **`StringUtils`**: `isEmpty()`, `isNotEmpty()` wrappers
- **`JsonUtils`**: Jackson-based JSON serialization/deserialization helpers
- **`DateTimeUtils`**: Time formatting, parsing, and timestamp conversion helpers
- **`HashUtils`**: Cryptographic hash utilities (e.g. SHA-256)
- **`template` (`com.dati.common.template`)**: Pebble-based SQL template engine and validation rules

## Permission Control Standards

### The Rule
`PermissionService` is the single place where access is decided:
- **Administrators** (the `ADMIN` role on the request's `User`) pass every check.
- **Regular users** can read a `SUBJECT` only with a `VIEW` grant on it, shown in the UI as "可问数". A legacy `EDIT` grant row still covers `VIEW` (`Permission.covers`); in permission checks `Permission.EDIT` means administrators only.
- Everything else is denied: data sources, every mutation, service management, logs, and any other resource.

Creation grants no permission: `createdBy` never appears in an access rule or a list query. Data source grants in `resource_acl` are not consulted in the first phase. Service visibility comes only from the active published snapshot, never the draft: a regular user's open service list includes an MCP service when its active snapshot contains at least one subject they can query, and the service detail endpoint `GET /v1/mcp-services/{id}` is administrators only. Service status is not part of the permission check, so a disabled service stays readable to that check; status only filters lists, where regular users see `PUBLISHED` services only.

Use the semantic assertions on `PermissionService`:
```java
// Root resource assertions (supports both String ID and PO entity overloads):
permissionService.requireDataSource(datasourceId, Permission.EDIT);
permissionService.requireSubject(subjectPo, Permission.VIEW);
permissionService.requireMcpService(servicePO, Permission.EDIT); // PO overload avoids redundant DB lookup
// Table detail, columns and column values: the table must belong to a queryable subject.
permissionService.requireTable(tableId);
```

### Where Checks Belong
- **New endpoints and actions default to administrators only.** `AuthInterceptor` rejects every `/v1` endpoint without `@OpenToUsers` unless the caller is an authenticated administrator; the public `POST /v1/auth/login` is the exception and requires no login. To let regular users call an endpoint, annotate the controller method with `@OpenToUsers` and add it to the expected list in `EndpointAccessContractTest`; the contract test fails when annotations and that list disagree. Do not put `permissionService.requireAdmin()` in controller actions. Only `GET /v1/auth/me` and `PUT /v1/auth/password` set `whilePasswordChangeRequired = true`; every other `/v1` endpoint returns 403 `AUTH010` while the account must change its password.
- **`@OpenToUsers` is read with `HandlerMethod.getMethodAnnotation`.** `AuthInterceptor` calls `HandlerMethod.getMethodAnnotation(OpenToUsers.class)`, which resolves the annotation through the method's type hierarchy, so a declaration on the handler method itself, on an interface default method, or on a superclass method is found. `EndpointAccessContractTest` reads it with the same method, so the endpoints the interceptor opens and the expected open list stay in agreement. Put the annotation directly on the controller method that serves the endpoint, so that opening the controller shows which endpoints are open to regular users without tracing interfaces or superclasses.
- **Protocol result cache keys exclude user attributes.** The `ToolResultCache` key for an MCP protocol `tools/call` holds the caller id and name, whether the caller is unrestricted, row grants and the queryable subjects, but not the user attributes that row policies can reference (`_attr.*`). The protocol endpoint accepts service-key calls only and replay is administrators only, so no request reaches that combination today. If user-identity calls are admitted into the protocol endpoint later, add the user attributes referenced by row policies to the cache key, or evict that user's cached entries when the attributes change.
- **Keep service-layer checks.** Assistant proposals, scheduled jobs, MCP endpoints and internal callers do not pass through the HTTP interceptor, so service entry points still check `requireAdmin()` and resource permissions themselves. Platform assistant mode (`AssistantMode.platform`, used to draft platform changes) is administrators only when creating a session, starting a chat turn, and reading or listing its sessions.
- **Lists filter in SQL by ACL, never by creator.** Subject lists use `SubjectDAO.findAllAccessible`; service lists load published services and filter them by the active snapshot's subjects in memory.
- **Cross-Resource Consistency**: Always verify that sub-resources actually belong to the parent resource specified in the request (e.g. In `ColumnValueService.extractValues`, verify that the column's table actually belongs to the given `datasourceId`).
- **Eliminate Redundant Lookups**: If the service has already loaded the root resource's PO, pass the PO entity to `permissionService.requireSubject(po, permission)` or `permissionService.requireMcpService(po, permission)`.
- **Dual-Channel Data Source Access**:
  - **User Channel** (`DataSourceService.getDataSource(id)`): For console REST APIs. Requires the `DATA_SOURCE` permission, which is administrators only.
  - **Internal Channel** (`DataSourceService.getDataSourceInternal(id)`): For MCP tool execution engines (e.g., `ExecuteSqlExecutor`, `ParameterizedSqlExecutor`). Authorization is governed at the `MCP_SERVICE` layer with DataScope table-level constraints; direct data source permission checks on the invoking user are bypassed.

## Key Rules

- **Metadata schema**: PostgreSQL is the dev and Compose default. Set `POSTGRES_PASSWORD` in `.env`, start PostgreSQL with `docker compose up -d --wait postgres` from the repo root, and set the matching `SPRING_DATASOURCE_PASSWORD` before running `mvn -pl app spring-boot:run` from `backend/`. Tests use in-memory H2. Flyway starts at V1 on an empty database; add a new versioned migration for every schema change, using vendor locations where SQL differs. Never edit a released migration. Hibernate uses `ddl-auto=validate`.
- **English only in code artifacts**: Log messages (`@Slf4j`), test `@DisplayName`, and code comments use English. Chinese is allowed only in user-facing text (i18n messages, PRD docs).
- **Naming**: `PascalCase` classes, `camelCase` methods, `lowercase` packages.
- **Braces**: Always use braces `{}` for `if` / `for` / `while` blocks, even for single statements. One-liners are not allowed.
- **Injection**: Constructor injection only (`private final`).
- **Lombok**: Used throughout the project. POs use `@Getter`/`@Setter`; `@FieldNameConstants` is optional and PO-only; `@Slf4j` as needed.
- **Response**: Return `IdResponse` for mutations. Return `PageResponse<T>` for paginated lists; raw `List<T>` is acceptable for metadata queries (schemas, tables, columns) where pagination is unnecessary.
- **Exception**: Use `DatiException` for business errors, log with `@Slf4j`.
  - Add new `ErrorCode` entries for new business scenarios (follow existing prefix conventions)
  - Add the matching `error.<CODE>` entry to `ErrorCodeMessages_zh_CN.properties`
  - All exceptions return unified `ErrorResponse` with proper HTTP status codes
- **JSON**: Dev profile uses `SNAKE_CASE` naming strategy.
- **Security**: Passwords encrypted via `EncryptionUtils` in mapper layer.
