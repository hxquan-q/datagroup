import { del, get, http, post } from "./http";

export type AssistantContext = { subject_id?: string; mcp_service_id?: string; datasource_id?: string; table_id?: string };
export type AssistantConversation = { id: string; title: string | null; updated_at: string };
export type AssistantSource = { kind: "subject" | "metric" | "term"; id: string; label: string; subject_id: string };
export type AssistantCell = string | number | boolean | null;
export type AssistantResult = { columns: string[]; rows: AssistantCell[][]; truncated: boolean };
export type AssistantQueryReference = { id: string; arguments: { metric: string } };
export type AssistantProposal = {
  id: string;
  status: "PENDING" | "APPLIED" | "REJECTED" | "SUPERSEDED";
  change: {
    kind: "metric" | "term"; target_name: string; field: string;
    current_value: string; proposed_value: string; reason: string;
  };
};
export type AssistantTurn = {
  id: string;
  message: string;
  reply: string | null;
  status: "RUNNING" | "SUCCEEDED" | "FAILED";
  proposals: AssistantProposal[];
  artifacts: { sources: AssistantSource[]; results: AssistantResult[]; queries: AssistantQueryReference[] };
};
type TurnRequest = { conversation_id: string } & ({ message: string; context?: AssistantContext } | { retry: true });
type TurnResult = { turn: AssistantTurn; llm_configured: boolean };
type StreamEvent = { name: string; data: string };

const root = "/v1/assistant";
const conversations = `${root}/conversations`;
const conversationUrl = (id: string) => `${conversations}/${encodeURIComponent(id)}`;
const CLIENT_TIMEOUT = 105_000;

export const listAssistantConversations = () => get<AssistantConversation[]>(conversations);
export const createAssistantConversation = () => post<AssistantConversation>(conversations);
export const readAssistantConversation = (id: string) =>
  get<{ conversation: AssistantConversation; turns: AssistantTurn[] }>(conversationUrl(id));
export const renameAssistantConversation = (id: string, title: string) =>
  http.patch<unknown, AssistantConversation>(conversationUrl(id), { title });
export const deleteAssistantConversation = (id: string) => del<void>(conversationUrl(id));
export const cancelAssistantTurn = (id: string) => del<void>(`${conversationUrl(id)}/active-turn`);
export const rerunAssistantQuery = (conversationId: string, turnId: string, queryId: string) =>
  post<AssistantResult[]>(
    `${conversationUrl(conversationId)}/turns/${encodeURIComponent(turnId)}/queries/${encodeURIComponent(queryId)}`,
    undefined, undefined, CLIENT_TIMEOUT,
  );
export const decideAssistantProposal = (id: string, decision: "apply" | "reject") =>
  post<AssistantProposal>(`${root}/proposals/${encodeURIComponent(id)}/${decision}`);

export async function* readAssistantEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<StreamEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let pending = "";
  let name = "";
  let data: string[] = [];
  try {
    while (true) {
      const read = await reader.read();
      if (read.done) break;
      pending += decoder.decode(read.value, { stream: true });
      let end: number;
      while ((end = pending.indexOf("\n")) !== -1) {
        const line = pending.slice(0, end).replace(/\r$/, "");
        pending = pending.slice(end + 1);
        if (!line) {
          if (data.length) yield { name, data: data.join("\n") };
          name = "";
          data = [];
        } else if (line.startsWith("event:")) {
          name = line.slice(6).trim();
        } else if (line.startsWith("data:")) {
          data.push(line.slice(5).replace(/^ /, ""));
        }
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export async function streamAssistantTurn(request: TurnRequest, controller: AbortController, onDelta: (text: string) => void) {
  const timer = setTimeout(() => controller.abort(), CLIENT_TIMEOUT);
  try {
    const body = await http.post<unknown, ReadableStream<Uint8Array>>(`${root}/chat`, request, {
      adapter: "fetch", responseType: "stream", signal: controller.signal, timeout: CLIENT_TIMEOUT,
      headers: { Accept: "text/event-stream" },
    });
    for await (const event of readAssistantEvents(body)) {
      if (event.name === "delta") onDelta((JSON.parse(event.data) as { text: string }).text);
      if (event.name === "done") return JSON.parse(event.data) as TurnResult;
      if (event.name === "failed") throw new Error((JSON.parse(event.data) as { message: string }).message);
    }
    throw new Error("Assistant stream ended without a result");
  } finally {
    clearTimeout(timer);
  }
}
