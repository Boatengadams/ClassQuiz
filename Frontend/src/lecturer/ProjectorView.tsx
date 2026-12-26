import { useEffect, useRef, useState } from "react";
import { answersClosed } from "../components/ui";
import { Button } from "../components/Foundation";
import { shortName } from "../components/ui";
import type { CoachNote, LiveQuestion, RunLive } from "../api/types";

const LETTERS = ["A", "B", "C", "D"] as const;

/**
 * F88 (B59): how the class is answering each question of the open lap, as bars that fill as answers arrive. The
 * right letter is marked; counts only, never names. Used on the live lecture card and, larger, in projector mode.
 * On the projector (`large`) the room is watching: a question shows only how many have answered until its whole lap
 * is over for everyone (`lapOver`), so the screen never gives answers away to anyone still playing, including a
 * student who checked in late and hasn't been served it yet.
 */
export function LiveBoard({
  questions,
  large = false,
  lapOver = false,
}: {
  questions: LiveQuestion[];
  large?: boolean;
  /** True once the lap these questions belong to can't be played any more (the quiz ended). */
  lapOver?: boolean;
}) {
  if (!questions.length) return null;
  return (
    <ol className={`live-board ${large ? "is-large" : ""}`} aria-label="How the class is answering">
      {questions.map((q) => {
        const most = Math.max(1, ...LETTERS.map((l) => q.optionCounts[l]));
        const reveal = !large || lapOver;
        return (
          <li key={q.questionId} className={`live-board__question ${q.closed ? "is-closed" : ""}`}>
            <div className="live-board__head">
              <span className="live-board__number">Q{q.position}</span>
              <p>{q.text}</p>
              <span className="live-board__state">
                {q.answered}/{q.served} answered{q.closed ? " · closed" : ""}
              </span>
            </div>
            {reveal ? (
              <div className="live-board__bars">
                {LETTERS.map((letter) => (
                  <div
                    key={letter}
                    className={`live-board__bar ${letter === q.correctOption ? "is-right" : ""}`}
                    aria-label={`${letter}: ${q.optionCounts[letter]}${letter === q.correctOption ? ", the right answer" : ""}`}
                  >
                    <span className="live-board__letter">{letter}</span>
                    <span className="live-board__track" aria-hidden="true">
                      <span style={{ transform: `scaleX(${q.optionCounts[letter] / most})` }} />
                    </span>
                    <span className="live-board__count">{q.optionCounts[letter]}</span>
                  </div>
                ))}
              </div>
            ) : (
              <div
                className="live-board__progress"
                role="progressbar"
                aria-label="Answered so far"
                aria-valuemin={0}
                aria-valuemax={Math.max(1, q.served)}
                aria-valuenow={q.answered}
              >
                <span style={{ transform: `scaleX(${q.served ? q.answered / q.served : 0})` }} />
              </div>
            )}
            {q.timedOut > 0 && (
              <small className="live-board__timeouts">{q.timedOut} ran out of time</small>
            )}
          </li>
        );
      })}
    </ol>
  );
}

/** F88 (B60): the AI coach's notes, newest first: what the class seems to misunderstand and what to try next. */
export function CoachNotes({
  notes,
  questions,
}: {
  notes: CoachNote[];
  questions: LiveQuestion[];
}) {
  if (!notes.length) return null;
  const position = (id: string | null) => questions.find((q) => q.questionId === id)?.position;
  return (
    <section className="coach-notes" aria-labelledby="coach-notes-title">
      <h3 id="coach-notes-title">AI coach</h3>
      <ul>
        {notes.map((note) => (
          <li key={`${note.questionId ?? "summary"}-${note.createdAt}`} className="coach-note">
            <span className="coach-note__label">
              {note.questionId === null
                ? "Whole quiz"
                : position(note.questionId)
                  ? `Question ${position(note.questionId)}`
                  : "Earlier question"}
            </span>
            <p>{note.text}</p>
          </li>
        ))}
      </ul>
    </section>
  );
}

/**
 * F88: the projector: a full-screen view of the code (while check-in is open), the live board, the top ten and the
 * coach's newest note, sized for a room. It asks the browser for full screen when it can; Escape or the button closes.
 */
export default function ProjectorView({
  code,
  checkInOpen,
  quiz,
  onClose,
}: {
  code: string;
  checkInOpen: boolean;
  quiz: RunLive | null;
  onClose: () => void;
}) {
  const root = useRef<HTMLDivElement>(null);
  // answers are still taken for a short grace after the end: the room sees results only once that has passed
  const [now, setNow] = useState(Date.now());
  const closed = answersClosed(quiz?.status ?? "live", quiz?.endedAt ?? null, now);
  useEffect(() => {
    if (closed || quiz?.status !== "ended") return;
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [closed, quiz?.status]);
  useEffect(() => {
    const el = root.current;
    if (el && typeof el.requestFullscreen === "function")
      void el.requestFullscreen().catch(() => {});
    const onKey = (event: KeyboardEvent) => event.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("keydown", onKey);
      if (document.fullscreenElement) void document.exitFullscreen().catch(() => {});
    };
  }, [onClose]);

  return (
    <div
      ref={root}
      className="projector"
      role="dialog"
      aria-modal="true"
      aria-label="Projector view"
    >
      <div className="projector__bar">
        <span>{quiz?.title ?? "Lecture"}</span>
        <Button variant="secondary" size="sm" onClick={onClose}>
          Close projector view
        </Button>
      </div>
      {checkInOpen && (
        <p className="projector__code" aria-label={`Lecture code ${code.split("").join(" ")}`}>
          {code}
        </p>
      )}
      {quiz && (
        <div className="projector__grid">
          <LiveBoard questions={quiz.questions ?? []} large lapOver={closed} />
          <div className="projector__side">
            {quiz.topTen.length > 0 && (
              <ol className="projector__top">
                {quiz.topTen.map((row) => (
                  <li key={row.rank + row.displayName}>
                    <span>{row.rank}</span>
                    <strong>{shortName(row.displayName)}</strong>
                    <span>
                      {row.correct}/{row.total}
                    </span>
                  </li>
                ))}
              </ol>
            )}
            {/* coach notes can hint at answers: shown to the room only after the quiz */}
            {closed && (
              <CoachNotes notes={(quiz.coach ?? []).slice(0, 1)} questions={quiz.questions ?? []} />
            )}
          </div>
        </div>
      )}
    </div>
  );
}
