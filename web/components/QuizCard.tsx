"use client";
// The interactive quiz cards (a port of Parley's QuizCard.kt).
// answer: the automatic answer message already sent for this quiz (null if not answered).
// enabled: only the latest, unanswered quiz can be answered.
import { useMemo, useState } from "react";
import { QuizAnswers, shuffledForDisplay, splitAtGap, type Quiz } from "@/lib/quiz";

export type QuizVoice = {
  canSpeak: boolean;
  speak: (text: string) => void;
  canListen: boolean;
  listen: (onText: (text: string) => void, onError: (message: string) => void, onEnd: () => void) => () => void;
};

type Props = { quiz: Quiz; answer: string | null; enabled: boolean; voice: QuizVoice; onAnswer: (a: string) => void };

export function QuizCard(props: Props) {
  const { quiz } = props;
  switch (quiz.kind) {
    case "COMPLETE_SENTENCE":
      return <CompleteSentence {...props} quiz={quiz} />;
    case "MULTIPLE_CHOICE":
      return <MultipleChoice {...props} quiz={quiz} />;
    case "TRUE_FALSE":
      return <TrueFalse {...props} quiz={quiz} />;
    case "SPOT_THE_MISTAKE":
      return <SpotTheMistake {...props} quiz={quiz} />;
    case "TYPE_TRANSLATION":
      return <TypeTranslation {...props} quiz={quiz} />;
    case "CONNECT_PAIRS":
      return <ConnectPairs {...props} quiz={quiz} />;
    case "ARRANGE_SENTENCE":
      return <ArrangeSentence {...props} quiz={quiz} />;
    case "SORT_INTO_GROUPS":
      return <SortIntoGroups {...props} quiz={quiz} />;
    case "FLASHCARDS":
      return <Flashcards {...props} quiz={quiz} />;
    case "LISTEN_AND_CHOOSE":
      return <ListenAndChoose {...props} quiz={quiz} />;
    case "LISTEN_AND_REPEAT":
      return <ListenAndRepeat {...props} quiz={quiz} />;
    case "SAY_IT":
      return <SayIt {...props} quiz={quiz} />;
  }
}

type P<K extends Quiz["kind"]> = Omit<Props, "quiz"> & { quiz: Extract<Quiz, { kind: K }> };

function Frame({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="quiz">
      <div className="quiz-title">{title}</div>
      {children}
    </div>
  );
}

function Options({
  options,
  selected,
  enabled,
  onSelect,
  row = false,
}: {
  options: string[];
  selected: string | null;
  enabled: boolean;
  onSelect: (o: string) => void;
  row?: boolean;
}) {
  return (
    <div className={row ? "chips" : "options"}>
      {options.map((o, i) => (
        <button
          key={i}
          className={o === selected ? "btn filled" : "btn outline"}
          disabled={o !== selected && (!enabled || selected != null)}
          onClick={() => o !== selected && onSelect(o)}
        >
          {o}
        </button>
      ))}
    </div>
  );
}

function PlayButton({ voice, text }: { voice: QuizVoice; text: string }) {
  return (
    <button className="btn filled" disabled={!voice.canSpeak} onClick={() => voice.speak(text)}>
      🔊 Listen
    </button>
  );
}

function CompleteSentence({ quiz, answer, enabled, onAnswer }: P<"COMPLETE_SENTENCE">) {
  const selected = answer ? QuizAnswers.selectedFrom(answer) : null;
  const [before, after] = splitAtGap(quiz.sentence);
  return (
    <Frame title="Complete the sentence">
      <p className="quiz-text">
        {before}
        {selected ? <b className="filled-gap">{selected}</b> : "_____"}
        {after}
      </p>
      <Options row options={quiz.options} selected={selected} enabled={enabled} onSelect={(o) => onAnswer(QuizAnswers.selected(o))} />
    </Frame>
  );
}

function MultipleChoice({ quiz, answer, enabled, onAnswer }: P<"MULTIPLE_CHOICE">) {
  const selected = answer ? QuizAnswers.selectedFrom(answer) : null;
  return (
    <Frame title="Choose the answer">
      <p className="quiz-text">{quiz.question}</p>
      <Options options={quiz.options} selected={selected} enabled={enabled} onSelect={(o) => onAnswer(QuizAnswers.selected(o))} />
    </Frame>
  );
}

function TrueFalse({ quiz, answer, enabled, onAnswer }: P<"TRUE_FALSE">) {
  const selected = answer ? QuizAnswers.selectedFrom(answer) : null;
  return (
    <Frame title="True or false?">
      <p className="quiz-text">{quiz.statement}</p>
      <div className="row">
        {[
          ["true", "True"],
          ["false", "False"],
        ].map(([value, label]) => (
          <button
            key={value}
            className={value === selected ? "btn filled grow" : "btn outline grow"}
            disabled={value !== selected && (!enabled || selected != null)}
            onClick={() => value !== selected && onAnswer(QuizAnswers.selected(value))}
          >
            {label}
          </button>
        ))}
      </div>
    </Frame>
  );
}

function SpotTheMistake({ quiz, answer, enabled, onAnswer }: P<"SPOT_THE_MISTAKE">) {
  const tapped = answer ? QuizAnswers.tappedFrom(answer) : null;
  return (
    <Frame title="Tap the wrong word">
      <div className="chips">
        {quiz.words.map((w, i) => (
          <button
            key={i}
            className={w === tapped ? "btn danger" : "btn outline"}
            disabled={w !== tapped && (!enabled || tapped != null)}
            onClick={() => w !== tapped && onAnswer(QuizAnswers.tapped(w))}
          >
            {w}
          </button>
        ))}
      </div>
    </Frame>
  );
}

function TypeTranslation({ quiz, answer, enabled, onAnswer }: P<"TYPE_TRANSLATION">) {
  const sent = answer ? QuizAnswers.typedFrom(answer) : null;
  const [typed, setTyped] = useState("");
  return (
    <Frame title="Translate">
      <p className="quiz-text">{quiz.text}</p>
      {sent != null ? (
        <>
          <div className="hint">Your translation:</div>
          <p className="quiz-text">
            <b>{sent}</b>
          </p>
        </>
      ) : (
        <>
          <input
            className="field"
            value={typed}
            disabled={!enabled}
            placeholder="Your translation"
            onChange={(e) => setTyped(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && typed.trim() && enabled && onAnswer(QuizAnswers.typed(typed))}
          />
          <button className="btn filled end" disabled={!enabled || !typed.trim()} onClick={() => onAnswer(QuizAnswers.typed(typed))}>
            Check
          </button>
        </>
      )}
    </Frame>
  );
}

function ConnectPairs({ quiz, answer, enabled, onAnswer }: P<"CONNECT_PAIRS">) {
  const right = useMemo(() => shuffledForDisplay(quiz.right, quiz.left.join(", ")), [quiz]);
  const answered = answer ? QuizAnswers.pairsFrom(answer) : null;
  // left index -> right index (in shuffled order), in the order the pairs were made.
  const [pairs, setPairs] = useState<[number, number][]>([]);
  const [pendingLeft, setPendingLeft] = useState<number | null>(null);
  const [pendingRight, setPendingRight] = useState<number | null>(null);

  const pairUp = (l: number | null, r: number | null) => {
    if (l != null && r != null) {
      setPairs((p) => [...p, [l, r]]);
      setPendingLeft(null);
      setPendingRight(null);
    } else {
      setPendingLeft(l);
      setPendingRight(r);
    }
  };
  const numberOfLeft = (i: number) => {
    const k = pairs.findIndex((p) => p[0] === i);
    return k >= 0 ? k + 1 : null;
  };
  const numberOfRight = (j: number) => {
    const k = pairs.findIndex((p) => p[1] === j);
    return k >= 0 ? k + 1 : null;
  };
  const cls = (selected: boolean, n: number | null) => (selected ? "btn filled" : n != null ? "btn paired" : "btn outline");

  return (
    <Frame title="Connect the pairs">
      {answered ? (
        answered.map(([l, r], i) => (
          <p className="quiz-text" key={i}>
            {l} = {r}
          </p>
        ))
      ) : (
        <>
          <div className="pairs">
            <div className="options">
              {quiz.left.map((w, i) => {
                const n = numberOfLeft(i);
                return (
                  <button
                    key={i}
                    className={cls(pendingLeft === i, n)}
                    disabled={!enabled}
                    onClick={() =>
                      n != null ? setPairs(pairs.filter((p) => p[0] !== i)) : pairUp(pendingLeft === i ? null : i, pendingRight)
                    }
                  >
                    {n != null ? `${n} · ${w}` : w}
                  </button>
                );
              })}
            </div>
            <div className="options">
              {right.map((w, j) => {
                const n = numberOfRight(j);
                return (
                  <button
                    key={j}
                    className={cls(pendingRight === j, n)}
                    disabled={!enabled}
                    onClick={() =>
                      n != null ? setPairs(pairs.filter((p) => p[1] !== j)) : pairUp(pendingLeft, pendingRight === j ? null : j)
                    }
                  >
                    {n != null ? `${n} · ${w}` : w}
                  </button>
                );
              })}
            </div>
          </div>
          <button
            className="btn filled end"
            disabled={!enabled || pairs.length !== quiz.left.length}
            onClick={() => {
              const chosen = quiz.left.map((l, i) => [l, right[pairs.find((p) => p[0] === i)![1]]] as [string, string]);
              onAnswer(QuizAnswers.pairs(chosen));
            }}
          >
            Check
          </button>
        </>
      )}
    </Frame>
  );
}

function ArrangeSentence({ quiz, answer, enabled, onAnswer }: P<"ARRANGE_SENTENCE">) {
  const pile = useMemo(() => shuffledForDisplay(quiz.words, quiz.words.join(", ")), [quiz]);
  const answered = answer ? QuizAnswers.arrangedFrom(answer) : null;
  const [chosen, setChosen] = useState<number[]>([]);
  return (
    <Frame title="Build the sentence">
      {quiz.prompt && <p className="quiz-text">{quiz.prompt}</p>}
      {answered != null ? (
        <p className="quiz-text">
          <b>{answered}</b>
        </p>
      ) : (
        <>
          <div className="built">
            {chosen.length === 0 ? (
              <span className="hint">Tap the words below in the right order</span>
            ) : (
              <div className="chips">
                {chosen.map((pileIndex, pos) => (
                  <button key={pos} className="btn filled" disabled={!enabled} onClick={() => setChosen(chosen.filter((_, p) => p !== pos))}>
                    {pile[pileIndex]}
                  </button>
                ))}
              </div>
            )}
          </div>
          <div className="chips">
            {pile.map((w, i) => (
              <button key={i} className="btn outline" disabled={!enabled || chosen.includes(i)} onClick={() => setChosen([...chosen, i])}>
                {w}
              </button>
            ))}
          </div>
          <div className="row end">
            <button className="btn text" disabled={!enabled || !chosen.length} onClick={() => setChosen([])}>
              Clear
            </button>
            <button className="btn filled" disabled={!enabled || !chosen.length} onClick={() => onAnswer(QuizAnswers.arranged(chosen.map((i) => pile[i])))}>
              Done
            </button>
          </div>
        </>
      )}
    </Frame>
  );
}

function SortIntoGroups({ quiz, answer, enabled, onAnswer }: P<"SORT_INTO_GROUPS">) {
  const words = useMemo(() => shuffledForDisplay(quiz.words, quiz.words.join(", ")), [quiz]);
  const answered = answer ? QuizAnswers.sortedFrom(answer) : null;
  const [groupOf, setGroupOf] = useState<Record<number, number>>({});
  return (
    <Frame title="Sort into groups">
      {answered ? (
        answered.map(([g, ws], i) => (
          <p className="quiz-text" key={i}>
            <b>{g}: </b>
            {ws.join(", ")}
          </p>
        ))
      ) : (
        <>
          {words.map((w, wi) => (
            <div key={wi} className="sort-word">
              <div className="sort-label">{w}</div>
              <div className="chips">
                {quiz.groups.map((g, gi) => (
                  <button
                    key={gi}
                    className={groupOf[wi] === gi ? "chip on" : "chip"}
                    disabled={!enabled}
                    onClick={() => setGroupOf({ ...groupOf, [wi]: gi })}
                  >
                    {g}
                  </button>
                ))}
              </div>
            </div>
          ))}
          <button
            className="btn filled end"
            disabled={!enabled || Object.keys(groupOf).length !== words.length}
            onClick={() =>
              onAnswer(
                QuizAnswers.sorted(
                  quiz.groups.map((g, gi) => [g, words.filter((_, wi) => groupOf[wi] === gi)] as [string, string[]])
                )
              )
            }
          >
            Check
          </button>
        </>
      )}
    </Frame>
  );
}

function Flashcards({ quiz, answer, enabled, onAnswer }: P<"FLASHCARDS">) {
  const knewFromAnswer = answer ? QuizAnswers.knewFrom(answer) : null;
  const [position, setPosition] = useState(0);
  const [flipped, setFlipped] = useState(false);
  const [knew, setKnew] = useState<boolean[]>([]);

  const record = (knewIt: boolean) => {
    const results = [...knew, knewIt];
    setKnew(results);
    setFlipped(false);
    setPosition(position + 1);
    if (position + 1 >= quiz.cards.length) {
      const fronts = quiz.cards.map((c) => c[0]);
      onAnswer(QuizAnswers.flashcards(fronts.filter((_, i) => results[i]), fronts.filter((_, i) => !results[i])));
    }
  };

  return (
    <Frame title="Flashcards">
      {knewFromAnswer ? (
        quiz.cards.map(([front, back], i) => (
          <p className="quiz-text" key={i}>
            {knewFromAnswer.has(front) ? "✓" : "✗"} {front} – {back}
          </p>
        ))
      ) : position < quiz.cards.length ? (
        <>
          <div className="hint">
            Card {position + 1} of {quiz.cards.length}
          </div>
          <div className="flashcard">
            <div className="front">{quiz.cards[position][0]}</div>
            {flipped && <div className="back">{quiz.cards[position][1]}</div>}
          </div>
          {!flipped ? (
            <button className="btn filled wide" disabled={!enabled} onClick={() => setFlipped(true)}>
              Show answer
            </button>
          ) : (
            <div className="row">
              <button className="btn outline grow" disabled={!enabled} onClick={() => record(false)}>
                Didn&apos;t know
              </button>
              <button className="btn filled grow" disabled={!enabled} onClick={() => record(true)}>
                Knew it
              </button>
            </div>
          )}
        </>
      ) : null}
    </Frame>
  );
}

function ListenAndChoose({ quiz, answer, enabled, voice, onAnswer }: P<"LISTEN_AND_CHOOSE">) {
  const selected = answer ? QuizAnswers.selectedFrom(answer) : null;
  return (
    <Frame title="Listen and choose">
      <PlayButton voice={voice} text={quiz.sentence} />
      {selected ? (
        <>
          <div className="hint">The sentence was:</div>
          <p className="quiz-text">
            <b>{quiz.sentence}</b>
          </p>
        </>
      ) : (
        <div className="hint">Which one did you hear?</div>
      )}
      <Options options={quiz.options} selected={selected} enabled={enabled} onSelect={(o) => onAnswer(QuizAnswers.selected(o))} />
    </Frame>
  );
}

function ListenAndRepeat({ quiz, answer, enabled, voice, onAnswer }: P<"LISTEN_AND_REPEAT">) {
  const rating = answer ? QuizAnswers.selfRatedFrom(answer) : null;
  return (
    <Frame title="Listen and repeat">
      <p className="quiz-text">{quiz.sentence}</p>
      <div className="hint">Say it out loud, then listen and compare.</div>
      <PlayButton voice={voice} text={quiz.sentence} />
      {rating ? (
        <div className="hint">You rated it: {rating}</div>
      ) : (
        <div className="row">
          <button className="btn outline grow" disabled={!enabled} onClick={() => onAnswer(QuizAnswers.selfRated(QuizAnswers.NOT_QUITE))}>
            Not quite
          </button>
          <button className="btn filled grow" disabled={!enabled} onClick={() => onAnswer(QuizAnswers.selfRated(QuizAnswers.SOUNDED_SAME))}>
            Sounded the same
          </button>
        </div>
      )}
    </Frame>
  );
}

function SayIt({ quiz, answer, enabled, voice, onAnswer }: P<"SAY_IT">) {
  const recognised = answer ? QuizAnswers.recognisedFrom(answer) : null;
  const [heard, setHeard] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [stopper, setStopper] = useState<(() => void) | null>(null);
  const listening = stopper != null;

  return (
    <Frame title="Say it">
      <p className="quiz-text">{quiz.sentence}</p>
      {recognised != null ? (
        <>
          <div className="hint">The browser heard:</div>
          <p className="quiz-text">
            <b>{recognised}</b>
          </p>
        </>
      ) : answer != null ? (
        <div className="hint">Skipped</div>
      ) : (
        <>
          <div className="hint">{listening ? "Listening…" : heard != null ? "The browser heard:" : "Tap the mic and read the sentence aloud."}</div>
          {heard && (
            <p className="quiz-text">
              <b>{heard}</b>
            </p>
          )}
          {error && <div className="error-text">{error}</div>}
          <div className="row end">
            <button
              className={listening ? "btn danger round" : "btn filled round"}
              disabled={!enabled || !voice.canListen}
              aria-label={listening ? "Stop" : "Speak"}
              onClick={() => {
                if (listening) {
                  stopper?.();
                  return;
                }
                setError(null);
                setHeard(null);
                const stop = voice.listen(
                  (t) => setHeard(t),
                  (m) => setError(m),
                  () => setStopper(null)
                );
                setStopper(() => stop);
              }}
            >
              {listening ? "■" : "🎤"}
            </button>
            <button className="btn filled" disabled={!enabled || heard == null || listening} onClick={() => onAnswer(QuizAnswers.recognised(heard ?? ""))}>
              Send
            </button>
            <button className="btn text" disabled={!enabled} onClick={() => onAnswer(QuizAnswers.SKIPPED_MIC)}>
              Skip
            </button>
          </div>
        </>
      )}
    </Frame>
  );
}
