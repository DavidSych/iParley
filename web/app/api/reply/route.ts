import type { Language } from "@/lib/languages";
import type { QuizAvailability } from "@/lib/quiz";
import { requireLogin } from "@/lib/server/auth";
import { FriendlyError, tutorReply, type ContextMessage } from "@/lib/server/openai";
import { profileExists } from "@/lib/server/store";

// Long replies with note-writing can take a while.
export const maxDuration = 300;

// POST { profile, language, messages, quizzes, today } -> a stream of lines, each a JSON event:
//   {"text": "..."}    the reply so far
//   {"notes": true}    the tutor saved its notes for this language
//   {"done": "..."}    the finished reply
//   {"error": "..."}   something went wrong (readable message)
export async function POST(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;

  const { profile, language, messages, quizzes, today } = (await request.json()) as {
    profile: string;
    language: Language;
    messages: ContextMessage[];
    quizzes: QuizAvailability;
    today: string;
  };
  if (!(await profileExists(profile))) return Response.json({ error: "No such profile" }, { status: 404 });

  const encoder = new TextEncoder();
  const body = new ReadableStream({
    async start(controller) {
      const send = (event: object) => controller.enqueue(encoder.encode(JSON.stringify(event) + "\n"));
      let lastSent = 0;
      try {
        const reply = await tutorReply({
          profile,
          language,
          history: messages,
          quizzes,
          today,
          onText: (text) => {
            // Don't flood the connection: at most every 60 ms.
            const now = Date.now();
            if (now - lastSent > 60) {
              lastSent = now;
              send({ text });
            }
          },
          onNotesSaved: () => send({ notes: true }),
        });
        send({ done: reply });
      } catch (e) {
        send({
          error: e instanceof FriendlyError ? e.message : "Something went wrong on the server. Try again.",
        });
        if (!(e instanceof FriendlyError)) console.error(e);
      } finally {
        controller.close();
      }
    },
  });
  return new Response(body, {
    headers: { "Content-Type": "application/x-ndjson; charset=utf-8", "Cache-Control": "no-store" },
  });
}
