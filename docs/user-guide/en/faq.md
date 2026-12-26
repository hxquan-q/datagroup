# FAQ

## Accounts & Sign-in

### Q: What if I forgot my password or my account is locked?

Ask an administrator to reset the password under **People & Permissions**. After a reset you must change the password at first sign-in, and existing web sign-ins and API keys stop working at once. Five consecutive wrong passwords lock the account for 15 minutes; wait for the lock to expire. Existing web sign-ins and API keys are not affected by the lock. See [Accounts & Passwords](/en/account) for the full rules.

## Data Source Connection

### Q: Connection test failed?

1. Check if the JDBC connection string is correct
2. Verify the database is network accessible (if the platform runs in Docker and the database runs on the host machine, use `host.docker.internal` instead of `localhost`)
3. Verify username and password
4. Ensure remote access is enabled on the database

### Q: Which databases are supported?

MySQL, MariaDB, PostgreSQL, ClickHouse, and Apache Doris are currently supported.

## MCP Services

### Q: Can I modify a published service?

Modifications to a published service are saved as a draft; the live version keeps running. Click "Publish Changes" to create a new snapshot and apply the changes immediately. You can also disable, enable, or roll back to a previous version at any time.

### Q: Tool testing finds a metric, but the MCP client says it does not exist?

Tool testing on the service detail page reads the current draft configuration, while MCP clients access the published snapshot. After creating or editing a metric in a data subject, click "Publish Changes" on the service detail page so clients can find it. Clients can call `search_semantics` first to see the published metrics; when `query_metric` or `inspect_metric` cannot find a metric, the error lists similar or available metrics.

### Q: What is the MCP endpoint URL format?

The MCP endpoint is a JSON-RPC over HTTP interface (Streamable HTTP, MCP protocol 2025-11-25):

```
POST http://your-domain/{service-code}/mcp
```

For example, with service code `user-analysis`, the endpoint URL is:

```
POST http://your-domain/user-analysis/mcp
```

Requests must carry the `MCP-Protocol-Version: 2025-11-25` header and the service's key in `Authorization: Bearer <service key>`. Personal API keys and console sign-in tokens cannot call the MCP endpoint. Copy the full endpoint URL and per-client configuration from **Access → Connect clients** on the service detail page.

### Q: What if a service key leaks or calls are rejected?

An administrator regenerates the key under **Access → Service key**; the old key stops working at once. Then replace the environment variable in your clients with the new key. HTTP 401 means the key is missing or is not the service's current key; 403 means the source IP is outside the allowlist under **Access control**; 503 means the service is disabled.

### Q: What is the difference between Tool and Prompt?

| | Tool | Prompt |
|------|------|------|
| **Purpose** | Data query interface invoked by LLMs | Context template retrieved by LLMs |
| **Output** | SQL execution results | Rendered text |
| **Protocol** | `tools/list`, `tools/call` | `prompts/list`, `prompts/get` |

## Template Syntax

### Q: Template rendering result is wrong?

1. Use the "Test Render" button in the Tool editor to preview the result
2. Check that parameter names match those in the template
3. Confirm parameter types match the expected types in the SQL
4. See [Template Syntax](/en/template-syntax) for the behavior of each syntax element

### Q: How to debug complex conditional templates?

Break the complex template into several simple conditional blocks and test each branch separately.
