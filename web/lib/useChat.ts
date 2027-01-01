"use client";
// The conversation in one language: loads and saves it, starts sessions, asks the tutor.
// A port of Parley's ChatViewModel.kt.
import { useCallback, useEffect, useRef, useState } from "react";
import type { Language } from "./languages";
import { dailyCoachingNote, DAILY_NOTE_START, openingMessage, wrapUpMessage } from "./prompt";
import { findQuizProblem, quizAvailability, repairMessage, withoutBrokenQuiz, type QuizAvailability } from "./quiz";

export type ChatMessage = {
  fromUser: boolean;
  text: string;
  time: number;
  hidden?: boolean; // app messages the learner doesn't see (session start, daily note)
  automated?: boolean; // quiz answers sent by the app
  isError?: boolean; // shown in red, never saved
};

// A gap longer than this between messages counts as a new session.
const NEW_SESSION_AFTER_MS = 60 * 60 * 1000;
// How many times the tutor is asked to fix a quiz the app couldn't show.
const MAX_QUIZ_REPAIRS = 2;

const pad = (n: number) => String(n).padStart(2, "0");
export const todayIso = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
const nowIsoMinutes = () => {
  const d = new Date();
  return `${todayIso()}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};
const isToday = (millis: number) => new Date(millis).toDateString() === new Date().toDateString();

export class ReplyError extends Error {}

// Asks the server for the tutor's reply, streaming the text as it arrives.
async function askTutor(
  profile: string,
  language: Language,
  context: ChatMessage[],
  quizzes: QuizAvailability,
  onText: (text: string) => void,
  onNotesSaved: () => void
): Promise<string> {
  let response: Response;
  try {
    response = await fetch("/api/reply", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        profile,
        language,
        messages: context.map((m) => ({ fromUser: m.fromUser, text: m.text })),
        quizzes,
        today: todayIso(),
      }),
    });
  } catch {
    throw new ReplyError("Couldn't reach Parley. Check your internet connection.");
  }
  if (response.status === 401) throw new ReplyError("You're logged out. Reload the page and enter the password.");
  if (!response.ok || !response.body) {
    const error = await response.json().catch(() => ({}));
    throw new ReplyError(error.error ?? `The server answered ${response.status}. Try again.`);
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffered = "";
  for (;;) {
    let chunk: ReadableStreamReadResult<Uint8Array>;
    try {
      chunk = await reader.read();
    } catch {
      throw new ReplyError("The connection was interrupted. Try again.");
    }
    if (chunk.done) break;
    buffered += decoder.decode(chunk.value, { stream: true });
    let newline: number;
    while ((newline = buffered.indexOf("\n")) >= 0) {
      const line = buffered.slice(0, newline).trim();
      buffered = buffered.slice(newline + 1);
      if (!line) continue;
      const event = JSON.parse(line);
      if (event.text != null) onText(event.text);
      if (event.notes) onNotesSaved();
      if (event.error != null) throw new ReplyError(event.error);
      if (event.done != null) return event.done as string;
    }
  }
  throw new ReplyError("The connection was interrupted. Try again.");
}

export function useChat(profile: string, language: Language, canSpeak: boolean, canRecognise: boolean) {
  const [messages, setMessagesState] = useState<ChatMessage[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [waiting, setWaiting] = useState(false);
  const [streaming, setStreaming] = useState<string | null>(null);

  const messagesRef = useRef<ChatMessage[]>([]);
  const waitingRef = useRef(false);
  const quizzesRef = useRef(quizAvailability(language, canSpeak, canRecognise));
  const lastUserMessageRef = useRef(0);
  const lastNotesWriteRef = useRef(0);
  const saveQueue = useRef<Promise<unknown>>(Promise.resolve());
  const ended = useRef(false);

  quizzesRef.current = quizAvailability(language, canSpeak, canRecognise);

  const setMessages = (next: ChatMessage[]) => {
    messagesRef.current = next;
    setMessagesState(next);
  };
  const add = (...extra: ChatMessage[]) => setMessages([...messagesRef.current, ...extra]);

  // Saves the conversation (error messages are left out), one save at a time, in order.
  const save = useCallback(() => {
    const snapshot = messagesRef.current.filter((m) => !m.isError);
    saveQueue.current = saveQueue.current.then(() =>
      fetch("/api/chat", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ profile, language: language.code, messages: snapshot }),
      }).catch(() => {})
    );
  }, [profile, language.code]);

  // Gets the tutor's reply. A quiz the app can't show is quietly sent back for repair.
  const replyWithWorkingQuiz = async (context: ChatMessage[]): Promise<string> => {
    const onNotes = () => (lastNotesWriteRef.current = Date.now());
    let text = await askTutor(profile, language, context, quizzesRef.current, setStreaming, onNotes);
    const attempt = [...context];
    for (let i = 0; i < MAX_QUIZ_REPAIRS; i++) {
      const problem = findQuizProblem(text, quizzesRef.current);
      if (!problem) return text;
      setStreaming(null); // back to "Thinking…"
      attempt.push({ fromUser: false, text, time: Date.now() });
      attempt.push({ fromUser: true, text: repairMessage(problem), hidden: true, time: Date.now() });
      text = await askTutor(profile, language, attempt, quizzesRef.current, () => {}, onNotes);
    }
    if (!findQuizProblem(text, quizzesRef.current)) return text;
    const withoutQuiz = withoutBrokenQuiz(text);
    if (!withoutQuiz.trim()) throw new ReplyError("The tutor's quiz didn't come through. Try asking for another one.");
    return withoutQuiz;
  };

  const requestReply = async () => {
    waitingRef.current = true;
    setWaiting(true);
    setStreaming(null);
    let reply: ChatMessage;
    try {
      const context = messagesRef.current.filter((m) => !m.isError);
      reply = { fromUser: false, text: await replyWithWorkingQuiz(context), time: Date.now() };
    } catch (e) {
      reply = {
        fromUser: false,
        text: e instanceof ReplyError ? e.message : "Something went wrong. Try again.",
        isError: true,
        time: Date.now(),
      };
    }
    setStreaming(null);
    add(reply);
    waitingRef.current = false;
    setWaiting(false);
    if (!reply.isError) save();
  };

  const dailyNoteNeeded = () =>
    !messagesRef.current.some((m) => m.hidden && isToday(m.time) && m.text.startsWith(DAILY_NOTE_START));

  const addDailyNoteIfNeeded = () => {
    if (dailyNoteNeeded()) {
      add({ fromUser: true, text: dailyCoachingNote(language, todayIso()), hidden: true, time: Date.now() });
    }
  };

  // Load the conversation; after a break (or the first time) the tutor greets you.
  useEffect(() => {
    let cancelled = false;
    (async () => {
      let saved: ChatMessage[] = [];
      try {
        const response = await fetch(
          `/api/chat?profile=${encodeURIComponent(profile)}&language=${encodeURIComponent(language.code)}`
        );
        if (response.ok) saved = ((await response.json()).messages ?? []) as ChatMessage[];
      } catch {}
      if (cancelled) return;
      setMessages(saved);
      setLoaded(true);

      // Not if the last session never got going (the greeting is still waiting for you).
      const lastActivity = saved.at(-1)?.time ?? 0;
      const lastSessionStart = saved.findLastIndex((m) => m.hidden);
      const lastLearner = saved.findLastIndex((m) => m.fromUser && !m.hidden);
      const greetingUnanswered = lastSessionStart >= 0 && lastLearner < lastSessionStart;
      if (!greetingUnanswered && Date.now() - lastActivity > NEW_SESSION_AFTER_MS) {
        const opening = openingMessage(language, nowIsoMinutes());
        const text = dailyNoteNeeded() ? dailyCoachingNote(language, todayIso()) + "\n\n" + opening : opening;
        add({ fromUser: true, text, hidden: true, time: Date.now() });
        requestReply();
      }
    })();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [profile, language.code]);

  const send = (text: string) => {
    const trimmed = text.trim();
    if (!trimmed || waitingRef.current) return;
    addDailyNoteIfNeeded();
    add({ fromUser: true, text: trimmed, time: Date.now() });
    lastUserMessageRef.current = Date.now();
    save();
    requestReply();
  };

  // A quiz was answered: send the answer message (e.g. "Selected answer: be") automatically.
  const answerQuiz = (answer: string) => {
    if (waitingRef.current) return;
    addDailyNoteIfNeeded();
    add({ fromUser: true, text: answer, automated: true, time: Date.now() });
    lastUserMessageRef.current = Date.now();
    save();
    requestReply();
  };

  // Tapping the red error message: remove it and ask again.
  const retry = () => {
    const last = messagesRef.current.at(-1);
    if (waitingRef.current || !last?.isError) return;
    setMessages(messagesRef.current.slice(0, -1));
    requestReply();
  };

  // Leaving the chat: if you said something since the tutor last saved its notes, it gets one
  // more (hidden, unsaved) turn to update them.
  const endSession = () => {
    if (ended.current) return;
    ended.current = true;
    if (lastUserMessageRef.current <= lastNotesWriteRef.current) return;
    const context = [
      ...messagesRef.current.filter((m) => !m.isError),
      { fromUser: true, text: wrapUpMessage(language), hidden: true, time: Date.now() },
    ];
    askTutor(profile, language, context, quizzesRef.current, () => {}, () => {}).catch(() => {});
  };

  return { messages, loaded, waiting, streaming, send, answerQuiz, retry, endSession };
}
