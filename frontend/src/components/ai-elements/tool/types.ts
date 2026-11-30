// Minimal tool-invocation part types (compatible subset of the `ai` package types).
export interface ToolUIPart {
  type: `tool-${string}`
  state: "input-streaming" | "input-available" | "output-available" | "output-error"
  input?: unknown
  output?: unknown
  errorText?: string
}

export interface DynamicToolUIPart {
  type: "dynamic-tool"
  state: "input-streaming" | "input-available" | "output-available" | "output-error"
  toolName: string
  input?: unknown
  output?: unknown
  errorText?: string
}
