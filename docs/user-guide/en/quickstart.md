# Quick Start

You can get started with XIAOAI in two ways:
- **Option 1: Automated Operations via Agent** — Use the `dati-ops` skill to let an AI assistant configure data sources and publish services via conversation;
- **Option 2: Visual Configuration via Web Console** — Step through data source onboarding, subject scoping, and MCP service publishing in the browser console.

---

## Option 1: Automated Operations via dati-ops Skill

XIAOAI natively provides the official **`dati-ops`** operational skill compliant with the [Agent Skills Open Standard](https://agentskills.io). You can mount this skill into AI coding assistants (such as OpenCode, Claude Code, Antigravity, etc.) to let agents manage data sources, semantic modeling, and MCP service publishing automatically via natural language instructions.

### 1. Prerequisites & API Key Configuration

Before using `dati-ops`, obtain an API Key and ideally export it as an environment variable:

1. **Generate API Key**: Log in to XIAOAI, click **User Avatar → API Keys** in the top right, and click **Create API Key**. You can also manage keys under **Settings → API Keys** at the bottom of the left navigation. A key is shown only once when it is created, so save it right away;
2. **Configure Connection (Recommended)**: Export the environment variables in your terminal or shell profile (`~/.zshrc`, `~/.bashrc`, or workspace `.env`):
   ```bash
   export XIAOAI_BASE_URL="http://localhost:8085"  # XIAOAI URL; default port 8085, use your actual address if the port was changed
   export XIAOAI_API_KEY="sk_your_api_key_here"    # Your generated API Key
   ```
   When environment variables are set, the Agent will automatically read them without needing you to pass credentials in every conversation.

> **Tip**: You can identify the server URL in chat. Keep real API keys and database passwords in the client credential store or runtime environment, not in prompts or source control.

### 2. Skill Retrieval & Installation

* **Local Development**: Directly reference `skills/dati-ops/SKILL.md` in the repository;
* **Remote / Managed Environment**: Access the <a :href="$frontmatter.skillUrl" target="_blank" rel="noopener noreferrer">dati-ops Skill Directory</a> for the complete skill definition and utility scripts.

### 3. One-Prompt Automated Operations

Send your requirement directly to the Agent loaded with `dati-ops`:

> *"Use the configured read-only database connection to register orders and order_items and create an E-Commerce Analytics subject. Check its fields, metrics, and scope before publishing the MCP service."*

The Agent will automatically inspect OpenAPI specifications, test connectivity, batch sync tables and columns, extract enum values, establish subjects and terms, and publish a production-ready service!

---

## Option 2: Visual Configuration via Web Console

If you prefer configuring via the graphical interface, follow this standard workflow:

### 1. Connect Data Source & Metadata Extraction

Open **Data Sources** in the left navigation and click **New Data Source**:

1. Choose the database type (MySQL, MariaDB, PostgreSQL, ClickHouse, or Apache Doris), enter the JDBC URL, username, and password, and click **Test Connection**;
2. Save, then click **Manage Tables** on the data source row and click **Add Tables** to batch import physical tables;
3. When the database schema changes, click **Sync Columns** to fetch the latest definitions; **Sync History** shows the result of each sync. Click **Columns** on a table to review and govern its fields.

::: tip Core Concept: Why extract values from the database?
LLMs cannot reliably guess business enums from raw column names (like `status`, `pay_type`).
Open a table's **Columns**, switch to the **Value Matching** tab of an enum column, and click **Extract from Database**. XIAOAI inspects distinct values and records business mappings (e.g., `1 -> Pending`, `2 -> Completed`), drastically improving NL2SQL accuracy during semantic retrieval.
:::

### 2. Model Business Subjects & Terms

Open **Data Subjects** in the left navigation and click **New Subject**:

1. **Create Subject**: Select the associated data source, enter the subject name (e.g., "E-Commerce Analytics", "Financial Reconciliation"), and write a description;
2. **Add Tables (Narrow Down Scope)**: On the subject detail page, open **Tables** under **Semantic assets** in the left navigation and click **Add Table** to select only the core business tables relevant to this subject (e.g., selecting only `orders` and `order_items`);
3. **Define Terms & Relations**: Open **Terms**, click **Add Term**, enter business terms or metrics (e.g., `GMV`, `Average Order Value`, `Active Users`), and link them to tables or specific fields (so matching terms return relevant schemas);
4. **Define Metrics & Table Relations (as needed)**: Define metric logic under **Metrics** for `query_metric` and `inspect_metric`; under **Modeling & checks**, declare joins in **Relationships** and keep regression cases in **Quality checks** so they can run before publishing.

Publication preflight checks imported metadata without running SQL. A structured metric must still have its fact and dimension tables, time and dimension columns, and first-pass deduplication columns. If the table name matches multiple schemas, specify its schema. A row-permission dimension must map to a fact-table column or use one confirmed join that does not duplicate fact rows. Publication checks the snapshot it is about to save, so a join disappearing after preflight cannot activate a broken release. Refresh the metadata, repair the metric, and publish again; the active snapshot remains unchanged while you fix the draft.

Preview dbt YAML before selecting the metrics and relationships to import into the draft. The importer cannot replace a metric with locally configured parameters; update it in the metric editor instead. Before applying replacements, Datagroup rechecks the selected revisions. If another edit, deletion, or change to a bound column type makes the preview stale, nothing in the batch is applied. On HTTP 409 (SM037), preview again before applying. A rolled-back import does not leave entries in semantic search.

::: tip Core Concept: Why use subjects for "table scoping" and "semantic modeling"?
- **Precise Table Scoping**: An enterprise data source typically contains dozens or hundreds of tables (logs, system tables, sensitive tables). Exposing the entire database directly to an LLM consumes massive Prompt Tokens and leads to table-selection hallucinations. Subjects narrow down the scope to only the tables needed for a specific analytics domain, saving cost and increasing accuracy;
- **Decoupling Business Language from Physical Schema**: Users query using business language (e.g., "Check this month's GMV"), whereas physical database columns might be named `total_amount`. Term mapping connects business concepts to physical columns, allowing agents to align intent accurately via semantic search without guessing.
:::

### 3. Build & Publish MCP Service

Open **MCP Services** in the left navigation and click **New Service**:

1. **Basic Info**: Enter a unique service code (used as the MCP endpoint URL path), a name, and a description;
2. **Configure Data Scope**: Click **Add Data Scope** and choose the data sources or subjects this service may access. At least one is required;
3. **Configure Tools**:
   - **Prebuilt Tools**: These 9 read-only tools are enabled by default and can be turned off:
     - Semantic retrieval: Metadata Search `search_tables_and_terms`, Table Schema `get_table_schema`, List Tables & Terms `list_tables_and_terms`, Semantic Search `search_semantics`
     - Metric query: Query Metric `query_metric`, Inspect Metric `inspect_metric`
     - SQL execution: Execute SQL `execute_sql`, Execute Query Batch `execute_query_batch`, Get Sample Data `get_sample_data`
   - **Search Database Objects `search_objects`**: read-only, off by default, MySQL data sources only. Searches tables, views, stored procedures and functions, triggers, and events by name or comment and can return their full CREATE statements, which helps verify how a report procedure computes a figure. Only schemas covered by the data scope can be searched: schema-wide scope entries and the schemas of scoped tables. Tables and views return only scoped tables, and triggers only those on scoped tables; procedures, functions, and events of scoped schemas and their full definitions are visible, even when the body references tables outside the scope, so enable it only when those definitions may be shown to callers;
   - **Metadata Write Tools**: Update Table Metadata `update_table_metadata`, Update Column Metadata `update_column_metadata`, and Upsert Business Term `upsert_business_term` are off by default. Enable them only when agents should write metadata back;
   - **Custom Parameterized Tools**: Write template-driven parameterized SQL using context variables like `{{user_id}}` to prevent unauthorized cross-tenant data access;
4. **Publish**: Click **Publish**. After editing a published service, click **Publish Changes**. Click **Disable** to stop serving it.

::: tip Core Concept: Data Scope Isolation & Version Snapshots
- **Data Scope Isolation**: An MCP service can strictly access only data sources and subjects explicitly authorized in its scope. Unauthorized tables remain completely invisible to agents.
- **Drafts & Version Snapshots**: Edits take place in draft mode without affecting production; clicking "Publish Changes" creates an immutable snapshot that takes effect immediately, with one-click rollback support.
- **Tool tests use the draft**: Tool tests on the service detail page run against the current draft, while external MCP clients use the published snapshot. A metric or term you just added in a subject shows up in tests, but clients see it only after **Publish Changes**.
:::

### 4. Verify from an external Agent

External Agents use the published **MCP Streamable HTTP** endpoint. They do not need a connection to the business database or to open the built-in chat.

1. **Check the live version.** Confirm the service is enabled and published, and its scope includes only the intended subjects or data sources. Review pending semantic changes before publishing them.
2. **Connect the client.** Open **Access → Connect clients** on the service detail page. Step 1 is the service's **service key**; step 2 gives an install link, command or configuration for each client (Cursor, VS Code, Claude Code, Codex, Dify or curl); step 3 is the verification command. Each MCP service has its own service key, generated when the service is created and accepted only by that service; personal API keys and console sign-in tokens cannot call the MCP endpoint. Snippets reference the environment variable `DATAGROUP_MCP_KEY_<SERVICE CODE>` (upper-cased, `-` as `_`), so set the key on the machine that runs the client. For clients that only accept form input, such as Dify, select **Put the key in the snippets** to include the plaintext key. Use a platform URL reachable from the actual Agent. The browser's `localhost` is not another workstation or cloud Agent's host. Keep real keys out of repositories, prompts and screenshots.
3. **List tools with the service key.** Initialize the connection from the external client and verify that the intended read-only tools are visible. The console playground tests the draft and does not prove that an external client sees the published snapshot.
4. **Ask a question with a known answer.** For example, ask for last month's total using the published GMV definition. If `inspect_metric` and `query_metric` are available, inspect the definition before running it. Check the date range, unit, and source. If the metric is missing, ask for its definition rather than guessing SQL.
5. **Verify the boundary.** Use the same service key to confirm that data outside the service's data scope is unavailable. Calls made with the service key query within the service's data scope; change the scope and the published version instead of handing the Agent database credentials.

Treat a disabled service (503), an invalid service key (401), a source IP outside the allowlist (403), a missing tool, and a missing metric as different failures. Check the endpoint and published version before changing permissions.

### Manage the service key and access control

Editors of a service can show, copy and regenerate its key under **Access → Service key**. Regenerating invalidates the old key at once; clients still using it receive 401 on their next request until they switch to the new key.

**Access → Access control** sets:

- **Source IP allowlist**: one IP address or CIDR block per line; leave it empty to allow any address. Entries match the connection address the server sees; behind a reverse proxy, enter the proxy's address.
- **Per-call timeout**: 1–600 seconds; leave it empty for no service limit. A shorter timeout on a tool still applies.

### Verify a published service from the Agent host

Download `datagroup-verify.py` from step 3 of **Connect clients**. Review the hostname, service code and revision in the command; continue only if you trust that deployment. On the external Agent's host, set the service key in the environment variable `DATAGROUP_MCP_KEY_<SERVICE CODE>` shown on the page (or name another variable with `--token-env`) and run the command with Python 3. The verifier connects directly without following redirects. For remote HTTP, Check reachability sends one request without a key. Selecting Verify with service key generates a command with `--allow-plaintext-http` that transmits the key in cleartext.

The three checks verify that a request without a key is rejected, that the service key initializes the expected published service and version, and that the same snapshot returns a complete tool catalog. Append `--require-tool inspect_metric` to assert a catalog name. An older deployment without published identity, a release during the check, an incomplete catalog or a permission failure produces a nonzero exit status instead of a pass.

Discovery invokes no tools or SQL. A pass does not validate metric values; test these separately with the real client on approved data. Terminal results are not uploaded to the console.

### Move semantic assets between environments

A semantic package stores the semantic assets of one data source in a JSON file, so content prepared in a test environment can be moved to another: registered tables and field descriptions, field values, subjects with their terms, table relations, concepts, metrics and validation cases, and the MCP services that use only this data source. The file contains no database address or username, password, service keys, users, permissions or audit records; field values are omitted for tables with an enabled row policy.

1. **Export**: choose **Export semantic package** in a row's action menu on the data source list, or in the **Semantic package** menu on the data source details. You need edit permission on the data source.
2. **Import**: on the data source list of the target environment, click **Import semantic package** and follow the wizard:
   - **Choose file** reads the file and shows its source and contents. Nothing is written.
   - **Choose target**: for a **New data source**, enter the connection address, username and password for this environment (**Test Connection** checks them first). An **Existing data source** is matched by schema and table name and needs edit permission. **Import semantic package into this source** on the data source details preselects that source.
   - **Preview changes** connects to the target database and lists new, updated, unchanged and skipped items per kind of content. Tables and fields missing in the target database, and content that depends on them, are skipped with a reason. Nothing is written until you click **Start import**.
   - **Done** links to the next steps: review and publish the imported MCP services, and run the quality checks in each subject to confirm metric results on the new data.

The import only adds and updates content; nothing in the target is deleted. MCP services are imported as drafts with a new service key, so external clients cannot reach them until they are published. If the target changes after the preview, the import is rejected; preview again and retry.
