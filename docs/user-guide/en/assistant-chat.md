# Use AI Chat & Platform Assistant

XIAOAI provides two AI experiences that share the same model provider catalog while keeping their behavior and tools isolated: **Experience Chat** (for governed data Q&A) and the **Platform Assistant** (for platform configuration and semantic maintenance).

## Experience Chat (`/chat`)

Click **Ask Data**, the first item in the left navigation, to open Experience Chat and explore metric definitions and business terms, or query published MCP services you have access to. Experience Chat is read-only. Use the Platform Assistant to change metrics, terms and other platform settings.

- **Model picker**: Choose a model under the message box (defaults to the administrator's system default). Models that support reasoning effort show an effort selector; leave it blank to use the model's default.
- **Slash commands & MCP services**: Type `/` to insert a prompt for explaining a metric, looking up a term, or querying data. Type `@` or use the service picker under the message box to target a published MCP service—for example, select your quality metrics service and ask for last week's first-pass yield by production line.
- Use the sidebar toggle next to the title to show or hide **History**. You can rename or delete conversations and search titles or your own questions. Each conversation appears once. Select a matching excerpt to jump to the latest question containing your search text. Search excludes assistant replies and tool output. Ask Data and Platform Assistant keep your histories separate.

### Ask About One Subject

Open a subject under **Askable subjects** and click **Start asking**. The header links back to the subject. Select an example to fill in the message box, then edit and send the question when ready.

For a definition, choose **Ask about metric** or **Ask about term** on the overview, the metric detail page or the terms list. The question is ready to edit and is only sent when you submit it. Each item keeps its own draft in this tab until you reload or sign out.

These shortcuts use the current subject definitions. Select a service to query business data using its published metric definitions. The two can differ when an administrator has edited a definition and has yet to publish it.

Select a term under **Sources** to see its current definition, aliases and related tables and fields. The link follows the same record even if the term is renamed. Choose **Ask about term** to open a new question or **Back to terms** to browse the directory.

The picker lists the services you can use whose published version contains this subject. **Start asking** automatically selects a single match. If several match, choose one before querying business data. When none are available or you choose **No service selected**, you can still ask about metrics and terms within this subject.

Follow-up questions and reopened conversations keep the subject. If the original service is unavailable, refresh or choose **Continue without this service**. Re-running a saved query checks your current permissions within its original subject scope. Choose **New chat** to leave the subject.

### Inspect Results & Execution Steps

Expand **Process** on any response to inspect tool calls and status. Query results render as tables and include charts when suitable for categorical or trend comparison. Math equations and Mermaid diagrams render inline, and HTML/SVG code blocks can be opened in a standalone preview.

For a result with multiple rows, use **Filter table rows** to find a production line, order ID or value within the returned data. Both `12345` and `12,345` match a value displayed as `12,345`. Click a column heading to cycle through ascending, descending and original order. **Copy table** and **Export CSV** include only matching rows in the order shown. Filtering and sorting affect just that table. The chart stays the same and the query does not run again.

For a single metric total, use **Copy metric value** next to the number to copy its exact value without thousands separators. Metric tables and charts show the metric name for `metric_value`. Hover over a column heading to see its original name. When labels would collide, the original names remain visible. Table copies and CSV exports always keep the original column names.

Trend results show how the data was grouped. The time column shows the date, the Monday of each week or the first day of each month. The start is inclusive and the end is exclusive. For example, **2026-12-17 (inclusive) to 2026-12-20 (exclusive)** covers December 17, 18 and 19. The weekly row starts on Monday, December 14, and counts only those three days. A single period appears as a table without a trend line. Timestamps keep their original offsets.

Numeric identifiers such as production line numbers serve as category labels. A bar chart compares totals across lines. A daily trend shows a separate series for each line. Missing periods between observations leave gaps, while measured zeros appear at zero. Tables, copies and CSV exports contain only the rows returned by the query.

Grouped trends support up to four groups and 60 consecutive periods. For larger ranges, results grouped by multiple business dimensions or truncated grouped trends, use the table or ask again with a narrower scope.

Editing an earlier question or regenerating an answer replaces that turn. If later turns exist, confirmation is requested before removing them.

## Platform Assistant (Header Button)

Administrators can click **Platform Assistant** in the header or press `⌘K` (`Ctrl+K` on Windows) to open the panel on the right. Drag its left edge to resize it. The entry is hidden on the Ask Data, login and password change pages.

Open **History** to search titles and your questions across all pages. Select a matching excerpt to open the question. Unsent text stays with its conversation in this tab when you switch conversations or close the panel. Reloading the page or signing out clears these drafts. If another tab is generating an answer, you can draft your next question and send it when that answer is ready.

The Platform Assistant supports the following tasks.

- **Read-only inspection**: List accessible data sources, see which tables a database has and whether they are imported, search imported tables by data source, subject, or alias, inspect table columns and primary/unique/foreign keys, list subject table relations, and inspect an MCP service's scope, tools, unpublished changes, and whether it can be published. Administrators can also inspect configured model providers and models (API keys are never exposed).
- **Governed configuration proposals**: Import data dictionaries and draft natural-language proposals to connect a database, import its tables, and re-sync the columns of imported tables; create a subject with the tables it uses, add or remove subject tables, update or delete subjects; describe tables and columns and set their aliases; create, update, or delete table relations; create, update, or delete metrics; create or delete business terms and change their fields; or add model providers and models (admin only). For example, say "connect this MySQL and import the order tables from the sales database", then build a subject step by step in the conversation, from picking tables and describing them to relating them and defining metrics.
- **Publish as an MCP service**: Once a subject is ready, the assistant can create an MCP service over subjects or data sources, change its data scope, switch its read-only tools, publish it, and disable or re-enable it. Before it drafts a publish it runs the publish check; when something blocks publishing it explains that first and drafts nothing. After publishing it tells you the service endpoint, and callers authenticate with that service's service key (shown under Access → Service key on the service page). Deleting or rolling back a service, custom SQL tools, prompts, API keys, access grants, and enabling write tools that change platform metadata stay manual on their pages.
- **Passwords only on the card**: When you connect a database, enter its password on the proposal card, as you do for an API key. Do not put the password in the conversation or the JDBC URL; the assistant rejects such a proposal. After you confirm, the platform tests the connection and saves nothing if it fails; the proposal stays pending with the reason recorded, and the assistant explains it in the next turn. If only the password was wrong, enter it again on the same card and confirm.
- **See what a deletion removes**: When you delete a subject or remove tables from it, the proposal card lists what is deleted with it and how many (for example metrics, terms, and table relations). If any of that changes after the proposal is drafted, confirming it reports a conflict and you draft it again.
- **Explicit confirmation**: Every write is presented as a proposal card. It is validated and saved only after you confirm it in the UI; nothing changes before that. Applied changes stay in place when you edit or regenerate a turn.

## Configure Providers & Behavior

Administrators can open **Settings** at the bottom of the left navigation and choose **Model services** or **Assistant behavior**.

- **Providers**: Manage OpenAI-compatible providers and their child models in unified provider cards—test connections, discover or add models, toggle availability, set the system default model, and configure `reasoning_effort` levels. Experience Chat and Platform Assistant share this catalog.
  Disabling the default model or its provider clears the default selection. Chats using the default then use the deployment configuration. To restore the previous default, enable it and select it again. If a model you picked for a chat becomes unavailable, select another model.
- **Behavior**: Use the switcher in the top-right corner of the card to configure **Experience Chat** and **Platform Assistant** independently—including the custom system prompt, timeout (seconds), quick commands, and governed MCP query switches.
