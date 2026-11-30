# Use AI Chat & Platform Assistant

XIAOAI provides two AI experiences that share the same model provider catalog while keeping their behavior and tools isolated: **Experience Chat** (for governed data Q&A) and the **Platform Assistant** (for platform configuration and semantic maintenance).

## Experience Chat (`/chat`)

Open **Experience Chat** in the left navigation to explore metric definitions and business terms, or query published MCP services you have access to.

- **Model picker**: Choose a model under the message box (defaults to the administrator's system default). Models that support reasoning effort show an effort selector; leave it blank to use the model's default.
- **Slash commands & MCP services**: Type `/` to insert a prompt for explaining a metric, looking up a term, or querying data. Type `@` or use the service picker under the message box to target a published MCP service—for example, select your quality metrics service and ask for last week's first-pass yield by production line.
- **Conversation history**: Click the sidebar toggle next to the title to show or hide history, search by title, rename, or delete sessions.

### Inspect Results & Execution Steps

Expand **Process** on any response to inspect tool calls and status. Query results render as tables and include charts when suitable for categorical or trend comparison. Math equations and Mermaid diagrams render inline, and HTML/SVG code blocks can be opened in a standalone preview.

Editing an earlier question or regenerating an answer replaces that turn. If later turns exist, confirmation is requested before removing them. Already-applied business configuration changes remain intact.

## Platform Assistant (Floating Bubble)

Click the **Platform Assistant** floating bubble in the bottom-right corner (draggable across the viewport with persisted position) to configure the platform from any page:

- **Read-only inspection**: List accessible data sources, search tables by data source, subject, or alias, inspect table columns and primary/unique/foreign keys, and list subject table relations. Administrators can also inspect configured model providers and models (API keys are never exposed).
- **Governed configuration proposals**: Import data dictionaries and draft natural-language proposals to create or update subjects, create or delete business terms and table relations, update column descriptions and aliases, or add model providers and models (admin only).
- **Explicit confirmation**: Every write is presented as a proposal card and takes effect only after you explicitly confirm it in the UI.

## Configure Providers & Behavior

Administrators can open **System Settings → AI Assistant**:

- **Model Providers**: Manage OpenAI-compatible providers and their child models in unified provider cards—test connections, discover or add models, toggle availability, set the system default model, and configure `reasoning_effort` levels. Experience Chat and Platform Assistant share this catalog.
- **Assistant Behavior**: Use the top-right switcher on the card to configure **Experience Chat** and **Platform Assistant** independently—including system prompts, maximum tool rounds, timeouts, slash commands, and governed MCP query switches.
