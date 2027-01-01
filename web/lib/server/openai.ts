// Talks to OpenAI's Responses API with streaming, using the API key stored on the server
// (OPENAI_API_KEY; visitors never see it). Ported from Parley's ResponsesApi.kt.
import "server-only";
import type { Language } from "../languages";
import { instructions } from "../prompt";
import type { QuizAvailability } from "../quiz";
import * as store from "./store";

const BASE_URL = process.env.OPENAI_BASE_URL || "https://api.openai.com/v1";
const MODEL = process.env.OPENAI_MODEL || "gpt-6.1-terra";
const REASONING_EFFORT = process.env.OPENAI_REASONING_EFFORT || "low";

// How many times in one reply the tutor may call a tool (write notes) before answering.
const MAX_TOOL_ROUNDS = 4;
// How many of the most recent messages are sent to the tutor as context.
const MAX_CONTEXT_MESSAGES = 60;

export class FriendlyError extends Error {}
export { MAX_TOOL_ROUNDS, MAX_CONTEXT_MESSAGES, runTool, joinParts, TOOLS };

export type ContextMessage = { fromUser: boolean; text: string };

export type FunctionCall = { callId: string; name: string; arguments: string };

// The tool the tutor uses to update its notes: its ONLY way to change anything, and it can
// only rewrite this profile's master notes and the current language's notes.
const TOOLS = [
  {
    type: "function",
    name: "write_notes",
    description:
      "Replace the full text of one of your private notes documents. " +
      "Always send the complete updated document, keeping everything that is still useful.",
    parameters: {
      type: "object",
      properties: {
        document: {
          type: "string",
          enum: ["master", "language"],
          description:
            '"master" for the notes about the learner across all languages, ' +
            '"language" for the notes about the current language.',
        },
        content: { type: "string", description: "The complete new text of the document, in Markdown." },
      },
      required: ["document", "content"],
      additionalProperties: false,
    },
    strict: true,
  },
];

async function runTool(call: FunctionCall, profile: string, language: Language): Promise<string> {
  if (call.name !== "write_notes") return `Error: unknown tool ${call.name}.`;
  try {
    const args = JSON.parse(call.arguments) as { document?: string; content?: string };
    const content = args.content ?? "";
    if (!content.trim()) return "Error: content was empty, nothing saved.";
    if (args.document === "master") await store.writeMasterNotes(profile, content);
    else if (args.document === "language") await store.writeLanguageNotes(profile, language, content);
    else return 'Error: document must be "master" or "language".';
    return `Saved the ${args.document} notes.`;
  } catch (e) {
    return `Error: could not save the notes (${(e as Error).message}).`;
  }
}

const joinParts = (first: string, second: string) =>
  !first.trim() ? second : !second.trim() ? first : first.trimEnd() + "\n\n" + second.trimStart();

// One tutor reply, including any note-writing in between. onText gets the whole text so far.
// onNotesSaved is told when the language notes were written.
export async function tutorReply(opts: {
  profile: string;
  language: Language;
  history: ContextMessage[];
  quizzes: QuizAvailability;
  today: string;
  onText: (text: string) => void;
  onNotesSaved: () => void;
}): Promise<string> {
  // With an NVIDIA key set, use NVIDIA NIM instead of OpenAI.
  if (process.env.NVIDIA_API_KEY) return (await import("./nim")).nimTutorReply(opts);
  const { profile, language, quizzes, today, onText } = opts;
  const input: unknown[] = opts.history
    .slice(-MAX_CONTEXT_MESSAGES)
    .map((m) => ({ role: m.fromUser ? "user" : "assistant", content: m.text }));

  let reply = "";
  for (let round = 0; round < MAX_TOOL_ROUNDS; round++) {
    // Re-read the notes each round, so the model sees what it just saved.
    const [master, languageNotes] = await Promise.all([
      store.readMasterNotes(profile),
      store.readLanguageNotes(profile, language),
    ]);
    const body = {
      model: MODEL,
      instructions: instructions(language, master, languageNotes, quizzes, today),
      input: [...input],
      tools: TOOLS,
      store: false, // don't keep the conversation on OpenAI's servers
      stream: true,
      reasoning: { effort: REASONING_EFFORT },
    };
    const before = reply;
    const result = await stream(body, (partial) => onText(joinParts(before, partial)));
    reply = joinParts(before, result.text);

    if (result.calls.length === 0) {
      if (!reply.trim()) throw new FriendlyError("OpenAI sent an empty answer. Try again.");
      return reply.trim();
    }
    if (result.text.trim()) input.push({ role: "assistant", content: result.text });
    for (const call of result.calls) {
      input.push({ type: "function_call", call_id: call.callId, name: call.name, arguments: call.arguments });
      const output = await runTool(call, profile, language);
      if (output.startsWith("Saved the language")) opts.onNotesSaved();
      input.push({ type: "function_call_output", call_id: call.callId, output });
    }
  }
  if (!reply.trim()) throw new FriendlyError("The tutor got stuck. Try again.");
  return reply.trim();
}

function friendlyError(status: number, code: string, detail: string): string {
  const outOfCredit = ["quota", "billing", "credit"].some(
    (w) => code.toLowerCase().includes(w) || detail.toLowerCase().includes(w)
  );
  if (status === 401) return "The server's OpenAI API key was rejected. Check OPENAI_API_KEY on Vercel.";
  if (status === 429 && outOfCredit) {
    return "The OpenAI account has no credit left. Add credit at platform.openai.com (Billing).";
  }
  if (status === 429) return "OpenAI is limiting requests. Wait a moment and try again.";
  if (status >= 500) return "OpenAI is having problems right now. Try again in a minute.";
  return `OpenAI returned an error (${status}${code ? " " + code : ""}): ${detail}`;
}

// Sends one request and reads the stream of events.
async function stream(
  body: unknown,
  onText: (text: string) => void
): Promise<{ text: string; calls: FunctionCall[] }> {
  const apiKey = process.env.OPENAI_API_KEY;
  if (!apiKey) throw new FriendlyError("OPENAI_API_KEY isn't set on the server.");

  let response: Response;
  try {
    response = await fetch(`${BASE_URL}/responses`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
        Accept: "text/event-stream",
      },
      body: JSON.stringify(body),
    });
  } catch {
    throw new FriendlyError("The server couldn't reach OpenAI. Try again.");
  }
  if (!response.ok || !response.body) {
    const text = await response.text().catch(() => "");
    let code = "";
    let detail = "unknown error";
    try {
      const error = JSON.parse(text).error ?? {};
      code = error.code ?? error.type ?? "";
      detail = error.message ?? detail;
    } catch {}
    throw new FriendlyError(friendlyError(response.status, code, detail));
  }

  const decoder = new TextDecoder();
  const reader = response.body.getReader();
  let buffered = "";
  let text = "";
  const calls = new Map<string, FunctionCall>();
  const addCall = (item: any) => {
    if (item?.type === "function_call" && item.call_id && !calls.has(item.call_id)) {
      calls.set(item.call_id, { callId: item.call_id, name: item.name ?? "", arguments: item.arguments ?? "{}" });
    }
  };

  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffered += decoder.decode(value, { stream: true });
    let newline: number;
    while ((newline = buffered.indexOf("\n")) >= 0) {
      const line = buffered.slice(0, newline).trim();
      buffered = buffered.slice(newline + 1);
      if (!line.startsWith("data:")) continue;
      const data = line.slice(5).trim();
      if (!data || data === "[DONE]") continue;
      let event: any;
      try {
        event = JSON.parse(data);
      } catch {
        continue;
      }
      switch (event.type) {
        case "response.output_text.delta":
          text += event.delta ?? "";
          onText(text);
          break;
        case "response.output_item.done":
          addCall(event.item);
          break;
        case "response.completed":
          for (const item of event.response?.output ?? []) addCall(item);
          return { text, calls: [...calls.values()] };
        case "response.failed": {
          const error = event.response?.error ?? {};
          throw new FriendlyError(friendlyError(200, error.code ?? "", error.message ?? "The reply failed."));
        }
        case "response.incomplete": {
          const reason = event.response?.incomplete_details?.reason;
          throw new FriendlyError(`The reply was cut off${reason ? ` (${reason})` : ""}. Try again.`);
        }
        case "error": {
          const error = event.error ?? event;
          throw new FriendlyError(friendlyError(200, error.code ?? "", error.message ?? "unknown error"));
        }
      }
    }
  }
  throw new FriendlyError("The connection to OpenAI was interrupted. Try again.");
}
