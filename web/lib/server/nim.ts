// Talks to NVIDIA NIM (an OpenAI-style Chat Completions API) with streaming, using the key
// stored on the server (NVIDIA_API_KEY; visitors never see it). Used instead of OpenAI when
// that key is set.
import "server-only";
import type { Language } from "../languages";
import { instructions } from "../prompt";
import type { QuizAvailability } from "../quiz";
import * as store from "./store";
import {
  FriendlyError,
  MAX_CONTEXT_MESSAGES,
  MAX_TOOL_ROUNDS,
  TOOLS,
  joinParts,
  runTool,
  type ContextMessage,
  type FunctionCall,
} from "./openai";

const BASE_URL = process.env.NVIDIA_BASE_URL || "https://integrate.api.nvidia.com/v1";
const MODEL = process.env.NVIDIA_MODEL || "moonshotai/kimi-k3.1-pro";
const REASONING_EFFORT = process.env.NVIDIA_REASONING_EFFORT || "low";

// The same write_notes tool, in the Chat Completions format.
const CHAT_TOOLS = TOOLS.map((tool) => ({
  type: "function",
  function: { name: tool.name, description: tool.description, parameters: tool.parameters },
}));

export async function nimTutorReply(opts: {
  profile: string;
  language: Language;
  history: ContextMessage[];
  quizzes: QuizAvailability;
  today: string;
  onText: (text: string) => void;
  onNotesSaved: () => void;
}): Promise<string> {
  const { profile, language, quizzes, today, onText } = opts;
  const messages: any[] = opts.history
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
      messages: [{ role: "system", content: instructions(language, master, languageNotes, quizzes, today) }, ...messages],
      tools: CHAT_TOOLS,
      max_tokens: 16384,
      stream: true,
      reasoning_effort: REASONING_EFFORT,
    };
    const before = reply;
    console.log(`[tutor] round ${round + 1}: asking ${MODEL} (${messages.length} messages)`);
    const result = await stream(body, (partial) => onText(joinParts(before, partial)));
    reply = joinParts(before, result.text);

    if (result.calls.length === 0) {
      if (!reply.trim()) throw new FriendlyError("NVIDIA sent an empty answer. Try again.");
      return reply.trim();
    }
    messages.push({
      role: "assistant",
      content: result.text || null,
      tool_calls: result.calls.map((c) => ({
        id: c.callId,
        type: "function",
        function: { name: c.name, arguments: c.arguments },
      })),
    });
    for (const call of result.calls) {
      const output = await runTool(call, profile, language);
      if (output.startsWith("Saved the language")) opts.onNotesSaved();
      messages.push({ role: "tool", tool_call_id: call.callId, content: output });
    }
  }
  if (!reply.trim()) throw new FriendlyError("The tutor got stuck. Try again.");
  return reply.trim();
}

function friendlyError(status: number, detail: string): string {
  if (status === 401 || status === 403) return "The server's NVIDIA API key was rejected. Check NVIDIA_API_KEY on Vercel.";
  if (status === 402) return "The NVIDIA account has no credits left (build.nvidia.com).";
  if (status === 404) return `NVIDIA doesn't know the model "${MODEL}". Check NVIDIA_MODEL on Vercel.`;
  if (status === 429) return "NVIDIA is limiting requests. Wait a moment and try again.";
  if (status >= 500) return "NVIDIA is having problems right now. Try again in a minute.";
  return `NVIDIA returned an error (${status}): ${detail}`;
}

// Hides the model's thinking if it arrives inside <think> tags in the answer itself.
function withoutThinking(text: string): string {
  let out = text.replace(/<think>[\s\S]*?<\/think>/g, "");
  const open = out.indexOf("<think>");
  if (open >= 0) out = out.slice(0, open);
  return out.replace(/^\s+/, "");
}

// Sends one request and reads the stream of chunks.
async function stream(
  body: unknown,
  onText: (text: string) => void
): Promise<{ text: string; calls: FunctionCall[] }> {
  const apiKey = process.env.NVIDIA_API_KEY;
  if (!apiKey) throw new FriendlyError("NVIDIA_API_KEY isn't set on the server.");

  const started = Date.now();
  const seconds = () => ((Date.now() - started) / 1000).toFixed(1) + " s";
  let response: Response;
  try {
    response = await fetch(`${BASE_URL}/chat/completions`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
        Accept: "text/event-stream",
      },
      body: JSON.stringify(body),
    });
  } catch {
    throw new FriendlyError("The server couldn't reach NVIDIA. Try again.");
  }
  console.log(`[tutor] NVIDIA answered with status ${response.status} after ${seconds()}`);
  if (!response.ok || !response.body) {
    const text = await response.text().catch(() => "");
    console.log(`[tutor] error body: ${text.slice(0, 500)}`);
    let detail = text.slice(0, 300) || "unknown error";
    try {
      const json = JSON.parse(text);
      detail = json.error?.message ?? json.detail ?? json.message ?? detail;
    } catch {}
    throw new FriendlyError(friendlyError(response.status, String(detail)));
  }

  const decoder = new TextDecoder();
  const reader = response.body.getReader();
  let buffered = "";
  let raw = "";
  let finish = "";
  // Tool calls arrive in pieces, keyed by their index.
  const calls = new Map<number, FunctionCall>();
  // Progress for the Vercel logs: when thinking and answering start, and a heartbeat.
  let thinkingChars = 0;
  let loggedThinking = false;
  let loggedAnswer = false;
  let lastBeat = Date.now();
  const beat = () => {
    if (Date.now() - lastBeat < 15000) return;
    lastBeat = Date.now();
    console.log(`[tutor] still going after ${seconds()}: ${thinkingChars} characters of thinking, ${raw.length} of answer`);
  };

  const result = () => ({
    text: withoutThinking(raw).trim(),
    calls: [...calls.values()]
      .filter((c) => c.name)
      .map((c, i) => ({ ...c, callId: c.callId || `call_${i}`, arguments: c.arguments || "{}" })),
  });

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
      if (data === "[DONE]") {
        console.log(`[tutor] done after ${seconds()} (${finish || "no reason"}, ${calls.size} tool calls, ${thinkingChars} thinking characters)`);
        return finishOrFail(result(), finish);
      }
      if (!data) continue;
      let chunk: any;
      try {
        chunk = JSON.parse(data);
      } catch {
        continue;
      }
      if (chunk.error) throw new FriendlyError(friendlyError(200, chunk.error.message ?? "unknown error"));
      const choice = chunk.choices?.[0];
      if (!choice) continue;
      const delta = choice.delta ?? {};
      const thinking = delta.reasoning_content ?? delta.reasoning;
      if (typeof thinking === "string" && thinking) {
        thinkingChars += thinking.length;
        if (!loggedThinking) console.log(`[tutor] thinking started after ${seconds()}`);
        loggedThinking = true;
      }
      if (typeof delta.content === "string" && delta.content && !loggedAnswer) {
        console.log(`[tutor] answer started after ${seconds()}`);
        loggedAnswer = true;
      }
      beat();
      if (typeof delta.content === "string" && delta.content) {
        raw += delta.content;
        onText(withoutThinking(raw));
      }
      for (const piece of delta.tool_calls ?? []) {
        const index = piece.index ?? 0;
        const call = calls.get(index) ?? { callId: "", name: "", arguments: "" };
        if (piece.id) call.callId = piece.id;
        if (piece.function?.name) call.name += piece.function.name;
        if (piece.function?.arguments) call.arguments += piece.function.arguments;
        calls.set(index, call);
      }
      if (choice.finish_reason) finish = choice.finish_reason;
    }
  }
  if (finish) return finishOrFail(result(), finish);
  throw new FriendlyError("The connection to NVIDIA was interrupted. Try again.");
}

function finishOrFail(result: { text: string; calls: FunctionCall[] }, finish: string) {
  if (finish === "length" && result.calls.length === 0) {
    throw new FriendlyError("The reply was cut off (too long). Try again.");
  }
  return result;
}
