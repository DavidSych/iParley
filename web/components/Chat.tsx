"use client";
// The chat with the tutor in one language.
import { useEffect, useMemo, useRef, useState } from "react";
import { localeTag, supportsVoice, type Language } from "@/lib/languages";
import { parseMessage, spokenText } from "@/lib/quiz";
import { useChat, type ChatMessage } from "@/lib/useChat";
import { canRecogniseSpeech, findVoice, listen, onVoicesReady, Speaker, unlockSpeech } from "@/lib/voice";
import { QuizCard, type QuizVoice } from "./QuizCard";

const formatDateTime = (millis: number) =>
  new Date(millis).toLocaleString(undefined, {
    weekday: "short",
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });

export function Chat({
  profile,
  language,
  readAloud,
  onToggleReadAloud,
  onBack,
}: {
  profile: string;
  language: Language;
  readAloud: boolean;
  onToggleReadAloud: () => void;
  onBack: () => void;
}) {
  const tag = localeTag(language);

  // What this browser can do for the language.
  const [canSpeak, setCanSpeak] = useState(false);
  const canRecognise = useMemo(() => supportsVoice(language) && canRecogniseSpeech(), [language]);
  useEffect(() => onVoicesReady(() => setCanSpeak(supportsVoice(language) && findVoice(tag) != null)), [language, tag]);

  const chat = useChat(profile, language, canSpeak, canRecognise);
  const speaker = useMemo(() => new Speaker(tag), [tag]);
  useEffect(() => () => {
    speaker.stop();
  }, [speaker]);
  useEffect(() => {
    speaker.setMuted(!readAloud);
  }, [speaker, readAloud]);

  // Read each new tutor reply aloud (once). While muted it carries on silently.
  const spokenCount = useRef<number | null>(null);
  useEffect(() => {
    if (!chat.loaded) return;
    if (spokenCount.current == null) {
      spokenCount.current = chat.messages.length; // don't read the saved history
      return;
    }
    if (chat.messages.length > spokenCount.current) {
      spokenCount.current = chat.messages.length;
      const last = chat.messages.at(-1)!;
      if (canSpeak && !last.fromUser && !last.isError && !last.hidden) speaker.speak(spokenText(last.text));
    }
  }, [chat.messages, chat.loaded, canSpeak, speaker]);

  // The mic fills the text box.
  const [draft, setDraft] = useState("");
  const [stopListening, setStopListening] = useState<(() => void) | null>(null);
  const [micError, setMicError] = useState<string | null>(null);
  const toggleMic = () => {
    unlockSpeech();
    if (stopListening) {
      stopListening();
      return;
    }
    speaker.stop();
    setMicError(null);
    const before = draft.trim();
    const stop = listen(
      tag,
      (text) => setDraft(before ? `${before} ${text}` : text),
      (message) => setMicError(message),
      () => setStopListening(null)
    );
    setStopListening(() => stop);
  };

  const quizVoice: QuizVoice = {
    canSpeak,
    speak: (text) => {
      unlockSpeech();
      speaker.speak(text, true);
    },
    canListen: canRecognise,
    listen: (onText, onError, onEnd) => {
      speaker.stop();
      return listen(tag, onText, onError, onEnd);
    },
  };

  const leave = () => {
    speaker.stop();
    stopListening?.();
    chat.endSession();
    onBack();
  };

  const sendDraft = () => {
    unlockSpeech();
    if (!draft.trim() || chat.waiting) return;
    stopListening?.();
    chat.send(draft);
    setDraft("");
  };

  // Keep the newest message in view.
  const bottom = useRef<HTMLDivElement>(null);
  useEffect(() => {
    bottom.current?.scrollIntoView({ block: "end" });
  }, [chat.messages.length, chat.streaming, chat.waiting]);

  const lastIndex = chat.messages.length - 1;
  const streamingParts = chat.streaming ? parseMessage(chat.streaming, true) : [];

  return (
    <div className="screen chat">
      <header className="bar">
        <button className="icon" onClick={leave} aria-label="Back">
          ←
        </button>
        <div className="bar-title">
          <div>{language.name}</div>
          {language.nativeName && language.nativeName !== language.name && <div className="sub">{language.nativeName}</div>}
        </div>
        {canSpeak && (
          <button
            className="icon"
            aria-label={readAloud ? "Mute" : "Unmute"}
            onClick={() => {
              unlockSpeech();
              speaker.setMuted(readAloud); // at once
              onToggleReadAloud();
            }}
          >
            {readAloud ? "🔊" : "🔇"}
          </button>
        )}
      </header>

      <main className="messages">
        {!chat.loaded && <div className="hint center">Loading…</div>}
        {chat.messages.map((m, index) => {
          if (m.automated) return null; // quiz answers show inside their quiz
          if (m.hidden) return <div key={index} className="divider">{formatDateTime(m.time)}</div>;
          if (m.isError) {
            const canRetry = index === lastIndex && !chat.waiting;
            return (
              <Bubble key={index} message={m} onClick={canRetry ? chat.retry : undefined} footer={canRetry ? "Tap to try again" : undefined} />
            );
          }
          if (m.fromUser) return <Bubble key={index} message={m} />;
          const next = chat.messages[index + 1];
          const answer = next?.automated ? next.text : null;
          const canAnswer = index === lastIndex && !chat.waiting;
          return (
            <TutorMessage
              key={index}
              text={m.text}
              answer={answer}
              canAnswer={canAnswer}
              voice={quizVoice}
              onAnswer={(a) => {
                unlockSpeech();
                chat.answerQuiz(a);
              }}
              onClick={canSpeak ? () => {
                unlockSpeech();
                speaker.speak(spokenText(m.text), true);
              } : undefined}
            />
          );
        })}
        {chat.waiting &&
          (chat.streaming && streamingParts.length ? (
            <TutorMessage text={chat.streaming} streaming answer={null} canAnswer={false} voice={quizVoice} onAnswer={() => {}} />
          ) : (
            <div className="hint">Thinking…</div>
          ))}
        <div ref={bottom} />
      </main>

      <footer className="composer">
        {micError && <div className="error-text">{micError}</div>}
        <div className="row">
          {canRecognise && (
            <button className={stopListening ? "btn danger round" : "btn outline round"} onClick={toggleMic} aria-label={stopListening ? "Stop listening" : "Speak"}>
              {stopListening ? "■" : "🎤"}
            </button>
          )}
          <textarea
            className="field grow"
            rows={1}
            value={draft}
            placeholder={stopListening ? "Listening…" : `Write in ${language.name}…`}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                sendDraft();
              }
            }}
          />
          <button className="btn filled round" onClick={sendDraft} disabled={!draft.trim() || chat.waiting} aria-label="Send">
            ➤
          </button>
        </div>
      </footer>
    </div>
  );
}

function TutorMessage({
  text,
  answer,
  canAnswer,
  voice,
  onAnswer,
  onClick,
  streaming = false,
}: {
  text: string;
  answer: string | null;
  canAnswer: boolean;
  voice: QuizVoice;
  onAnswer: (a: string) => void;
  onClick?: () => void;
  streaming?: boolean;
}) {
  const parts = useMemo(() => parseMessage(text, streaming), [text, streaming]);
  return (
    <>
      {parts.map((part, i) =>
        part.kind === "TEXT" ? (
          <Bubble key={i} message={{ fromUser: false, text: part.text, time: 0 }} onClick={onClick} />
        ) : (
          <QuizCard key={i} quiz={part} answer={answer} enabled={canAnswer} voice={voice} onAnswer={onAnswer} />
        )
      )}
    </>
  );
}

function Bubble({ message, onClick, footer }: { message: ChatMessage; onClick?: () => void; footer?: string }) {
  const cls = message.isError ? "bubble error" : message.fromUser ? "bubble mine" : "bubble tutor";
  return (
    <div className={message.fromUser ? "bubble-row mine" : "bubble-row"}>
      <div className={cls + (onClick ? " tappable" : "")} onClick={onClick}>
        {message.text}
        {footer && <div className="footer">{footer}</div>}
      </div>
    </div>
  );
}
