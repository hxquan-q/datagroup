// Minimal tool-invocation part types (compatible subset of the `ai` package types).
export type ToolPartState =
  | "input-streaming"
  | "input-available"
  | "approval-requested"
  | "approval-responded"
  | "output-available"
  | "output-error"
  | "output-denied"

export interface ToolUIPart {
  type: `tool-${string}`
  state: ToolPartState
  input?: unknown
  output?: unknown
  errorText?: string
}

export interface DynamicToolUIPart {
  type: "dynamic-tool"
  state: ToolPartState
  toolName: string
  input?: unknown
  output?: unknown
  errorText?: string
}
