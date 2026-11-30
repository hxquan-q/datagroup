# Use the AI assistant

Open **Chat** to explore metric definitions and business terms, or query a MCP service you can edit.

## Start a conversation

- Pick a model under the message box. The assistant uses the administrator’s default unless you pick a different model. Supported models also show a reasoning effort control; leave it blank to use the model’s default.
- Type `/` to insert a prompt for explaining a metric, looking up a term, or querying data. Finish the prompt before sending it.
- Type `@` and select a service by name, or use the service picker under the message box. For example, select your quality metrics service, then ask for last week’s first-pass yield by production line.
- Use the sidebar button next to the conversation title to show or hide history. You can search conversations by title, rename them, or delete them.

## Read results and execution steps

Expand **Process** on an answer to see tools and their status. Query results appear in a table, with a horizontal bar chart when the data supports comparing categories. Answers can also render math and Mermaid diagrams. Open the preview action on an HTML or SVG code block to see it separately.

Editing an earlier question or regenerating its answer replaces that turn. If later turns exist, you’ll be asked to confirm before they’re removed. Changes already applied to business definitions stay in place.

## Configure the assistant

Administrators can go to **System Settings → Assistant Settings**:

- **Providers**: Configure a connection and its credentials, test the connection, and discover models.
- **Models**: Enable models, set the system default, and choose permitted and default reasoning levels for models whose provider accepts `reasoning_effort`.
- **Behavior**: Set the prompt, maximum tool rounds, and timeout. Quick commands and MCP queries have separate switches.
