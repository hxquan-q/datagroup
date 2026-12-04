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

> **Tip**: If environment variables are not set, you can also provide `baseUrl` and `apiKey` directly in your prompt to the Agent.

### 2. Skill Retrieval & Installation

* **Local Development**: Directly reference `skills/dati-ops/SKILL.md` in the repository;
* **Remote / Managed Environment**: Access the <a :href="$frontmatter.skillUrl" target="_blank" rel="noopener noreferrer">dati-ops Skill Directory</a> for the complete skill definition and utility scripts.

### 3. One-Prompt Automated Operations

Send your requirement directly to the Agent loaded with `dati-ops`:

> *"Connect my local MySQL order database (root/123456@localhost:3306/shop), sync the orders and order_items tables, create an 'E-Commerce Analytics' subject, and publish an MCP service."*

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
   - **Metadata Write Tools**: Update Table Metadata `update_table_metadata`, Update Column Metadata `update_column_metadata`, and Upsert Business Term `upsert_business_term` are off by default. Enable them only when agents should write metadata back;
   - **Custom Parameterized Tools**: Write template-driven parameterized SQL using context variables like `{{user_id}}` to prevent unauthorized cross-tenant data access;
4. **Publish**: Click **Publish**. After editing a published service, click **Publish Changes**. Click **Disable** to stop serving it.

::: tip Core Concept: Data Scope Isolation & Version Snapshots
- **Data Scope Isolation**: An MCP service can strictly access only data sources and subjects explicitly authorized in its scope. Unauthorized tables remain completely invisible to agents.
- **Drafts & Version Snapshots**: Edits take place in draft mode without affecting production; clicking "Publish Changes" creates an immutable snapshot that takes effect immediately, with one-click rollback support.
- **Tool tests use the draft**: Tool tests on the service detail page run against the current draft, while external MCP clients use the published snapshot. A metric or term you just added in a subject shows up in tests, but clients see it only after **Publish Changes**.
:::

### 4. Connect from Agent Clients

XIAOAI exposes endpoints using the standard **Model Context Protocol (Streamable HTTP)**. Once published, open the **Access Config** card on the service detail page: click the copy icon to the right of the **Service Endpoint** address to get the endpoint URL, or the copy icon at the top right of the **JSON Config** code block to get the client JSON config. Always use the endpoint copied there.

#### Client Configuration Example

For **OpenCode**, **Claude Code**, or **Cursor**, add the service to your MCP config (service code `order-analysis`, platform at the default `http://localhost:8085`):

```json
{
  "mcpServers": {
    "order-analysis": {
      "url": "http://localhost:8085/order-analysis/mcp",
      "type": "streamable-http",
      "headers": {
        "Authorization": "Bearer <YOUR_API_KEY>"
      }
    }
  }
}
```

::: tip API Key Credential
Replace `<YOUR_API_KEY>` with your actual token. You can generate one via **Manage API Keys** on the **Access Config** card, or by clicking **User Avatar → API Keys** in the top right.
:::

Once configured, the agent will automatically discover tools for schema retrieval and data querying during conversations.
