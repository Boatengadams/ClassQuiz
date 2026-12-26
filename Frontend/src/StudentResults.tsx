import { useEffect, useRef, useState } from "react";
import { Button, Card, Icon, ProgressBar } from "./components/Foundation";
import { celebrates, countdownText, initials, showsPodium, topPercent } from "./components/ui";
import { StudentLayout } from "./StudentEntryFlow";
import { formatDuration, ordinal, percent } from "./api/play";
import type { PlayReviewQuestion, RunRanking, RunRankRow, StudentResult } from "./api/types";
import { clickAttr } from "./observability/analytics";
import "./student-results.css";

// ── F41: icons the shared set doesn't have (decorative; the text beside them says the same) ──

function Glyph({ d, size = 20 }: { d: string; size?: number }) {
  return (
    <svg
      viewBox="0 0 24 24"
      width={size}
      height={size}
      aria-hidden="true"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d={d} />
    </svg>
  );
}

const GLYPH = {
  target:
    "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM12 13a1 1 0 1 0 0-2 1 1 0 0 0 0 2z",
  check: "M20 6 9 17l-5-5",
  clock: "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2",
  bolt: "M13 2 4 14h7l-1 8 9-12h-7l1-8z",
  hourglass: "M6 2h12M6 22h12M7 2v4a5 5 0 0 0 10 0V2M7 22v-4a5 5 0 0 1 10 0v4",
  up: "m6 15 6-6 6 6",
  down: "m6 9 6 6 6-6",
};

/** The trophy (src/assets/trophy.svg) painted in --color-gold through a CSS mask. */
function Trophy() {
  return <span className="results-trophy" aria-hidden="true" />;
}

function Avatar({
  name,
  place,
  celebrate = false,
}: {
  name: string;
  place?: number;
  celebrate?: boolean;
}) {
  return (
    <span
      className={`results-avatar${place && place <= 3 ? ` is-place-${place}` : ""}${celebrate ? " is-gold" : ""}`}
      aria-hidden="true"
    >
      {initials(name)}
    </span>
  );
}

/**
 * The hero card: the student's rank, its change, and their running totals. Gold and a trophy only for a top-3 rank
 * with at least 60 % correct (`celebrates`); otherwise a blue target and, between laps, encouragement.
 */
function HeroCard({
  snapshot,
  title,
  lap,
}: {
  snapshot: RunRanking;
  /** "Lap N complete" (a heading) after a lap, or "Your rank" on the final results. */
  title: string;
  /** The lap just played, when there is a next one. */
  lap?: number;
}) {
  const own = snapshot.own;
  const Title = lap !== undefined ? "h1" : "h2";
  if (!own) {
    return (
      <section className="results-hero" aria-label="Your rank">
        <div className="results-hero__top">
          <Title className="results-hero__title">{title}</Title>
          {lap !== undefined && snapshot.status === "provisional" && (
            <span className="results-hero__badge">Provisional</span>
          )}
        </div>
        <div className="results-hero__main">
          <span className="results-hero__mark">
            <Glyph d={GLYPH.target} size={28} />
          </span>
          <div>
            <strong className="results-hero__rank">–</strong>
            <span className="results-hero__of">Answer a question to get a rank.</span>
          </div>
        </div>
      </section>
    );
  }
  const celebrate = celebrates(own.rank, own.correct, own.total);
  const top = topPercent(own.rank, snapshot.studentCount);
  const ownName = snapshot.topTen.find((row) => row.own)?.displayName;
  return (
    <section className={`results-hero${celebrate ? " is-celebrating" : ""}`} aria-label="Your rank">
      <div className="results-hero__top">
        <Title className="results-hero__title">{title}</Title>
        <span className="results-hero__pills">
          {lap !== undefined && snapshot.status === "provisional" && (
            <span className="results-hero__badge">Provisional</span>
          )}
          {own.change !== 0 && (
            <span className={`rank-change-pill ${own.change > 0 ? "is-up" : "is-down"}`}>
              <Glyph d={own.change > 0 ? GLYPH.up : GLYPH.down} size={14} />
              {own.change > 0 ? `Up ${own.change}` : `Down ${-own.change}`}
            </span>
          )}
        </span>
      </div>
      <div className="results-hero__main">
        {ownName ? (
          <Avatar name={ownName} celebrate={celebrate} />
        ) : (
          <span className="results-hero__mark">
            <Glyph d={GLYPH.target} size={28} />
          </span>
        )}
        <div>
          <strong className={`results-hero__rank${own.tied ? " is-tied" : ""}`}>
            {own.tied ? `Tied ${ordinal(own.rank)}` : `#${own.rank}`}
          </strong>
          <span className="results-hero__of">
            of {snapshot.studentCount} student{snapshot.studentCount === 1 ? "" : "s"}
            {top !== null && <span className="results-hero__top-pct"> · Top {top}%</span>}
          </span>
        </div>
        {celebrate ? (
          <Trophy />
        ) : (
          ownName && (
            <span className="results-hero__mark is-corner">
              <Glyph d={GLYPH.target} size={24} />
            </span>
          )
        )}
      </div>
      {!celebrate && lap !== undefined && (
        <p className="results-hero__note">Keep going – lap {lap + 1} is a fresh start.</p>
      )}
      <dl className="results-hero__stats">
        <div>
          <dt>
            <Glyph d={GLYPH.check} size={16} /> Correct so far
          </dt>
          <dd>
            {own.correct} of {own.total}
          </dd>
        </div>
        <div>
          <dt>
            <Glyph d={GLYPH.clock} size={16} /> Total time so far
          </dt>
          <dd>{formatDuration(own.totalTimeMs)}</dd>
        </div>
      </dl>
    </section>
  );
}

function RankingList({ snapshot }: { snapshot: RunRanking }) {
  const rows = snapshot.topTen.slice(0, 10);
  if (!rows.length) return null;
  const podium = showsPodium(rows.length)
    ? [rows[1], rows[0], rows[2]].filter((row): row is RunRankRow => Boolean(row))
    : [];
  return (
    <section className="leaderboard" aria-labelledby="leaderboard-title">
      {podium.length > 0 && (
        <div className="leaderboard-podium" aria-label="Top three students">
          {podium.map((row) => (
            <div
              className={`podium-spot is-place-${Math.min(row.rank, 3)}`}
              key={`${row.rank}-${row.displayName}`}
            >
              <Avatar name={row.displayName} place={Math.min(row.rank, 3)} />
              <strong>{row.displayName}</strong>
              <small>
                {row.correct}/{row.total} · {formatDuration(row.totalTimeMs)}
              </small>
              <span className="podium-step">{row.rank}</span>
            </div>
          ))}
        </div>
      )}
      <div className="leaderboard-title">
        <h2 id="leaderboard-title">Top {rows.length}</h2>
        <span>Correct · Time</span>
      </div>
      <ol className="leaderboard-rows">
        {rows.map((row, index) => (
          <li
            key={`${row.rank}-${index}`}
            className={`leaderboard-row${row.rank <= 3 ? ` is-place-${row.rank}` : ""}${row.own ? " is-own" : ""}`}
          >
            <span className="leaderboard-row__rank">{row.rank}</span>
            <Avatar name={row.displayName} place={row.rank} />
            <span className="leaderboard-row__name">
              {row.displayName}
              {row.own && <span className="you-badge">You</span>}
            </span>
            <span className="leaderboard-row__score">
              <strong>
                {row.correct}/{row.total}
              </strong>
              <small>{formatDuration(row.totalTimeMs)}</small>
            </span>
          </li>
        ))}
      </ol>
    </section>
  );
}

const LAP_PAUSE_S = 15;

/** Between laps: the lap's ranking for 15 s (or until Continue), then the next lap or the waiting room. */
export function LapRankingScreen({
  lap,
  snapshot,
  offline,
  nextUnlocked,
  onCountdownComplete,
}: {
  lap: number;
  snapshot: RunRanking | null;
  offline: boolean;
  /** Whether the lecturer has already opened the next lap. */
  nextUnlocked: boolean;
  onCountdownComplete: () => void;
}) {
  const [seconds, setSeconds] = useState(LAP_PAUSE_S);
  const left = useRef(onCountdownComplete);
  left.current = onCountdownComplete;
  const done = useRef(false);
  const moveOn = () => {
    if (done.current) return;
    done.current = true;
    left.current();
  };
  useEffect(() => {
    const timer = window.setInterval(
      () =>
        setSeconds((current) => {
          if (current <= 1) {
            window.clearInterval(timer);
            window.setTimeout(moveOn, 0);
            return 0;
          }
          return current - 1;
        }),
      1000,
    );
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return (
    <StudentLayout offline={offline}>
      <div className="results-screen lap-results-screen">
        {snapshot ? (
          <>
            <HeroCard snapshot={snapshot} title={`Lap ${lap} complete`} lap={lap} />
            <RankingList snapshot={snapshot} />
          </>
        ) : (
          <>
            <h1 className="results-plain-title">Lap {lap} complete</h1>
            <div className="result-empty-state">
              <span>
                <Icon name="chart" />
              </span>
              <strong>Your ranking will appear shortly</strong>
              <p>We're waiting for the latest class results.</p>
            </div>
          </>
        )}
        <div className="lap-countdown">
          <div className="lap-countdown__text">
            <span className="lap-countdown__bolt">
              <Glyph d={GLYPH.bolt} size={18} />
            </span>
            <strong role="timer" aria-live="off">
              {countdownText(lap, nextUnlocked, seconds)}
            </strong>
            <Button size="sm" variant="secondary" onClick={moveOn}>
              Continue
            </Button>
          </div>
          <div className="lap-countdown__track" aria-hidden="true">
            <span style={{ transform: `scaleX(${seconds / LAP_PAUSE_S})` }} />
          </div>
        </div>
      </div>
    </StudentLayout>
  );
}

/**
 * The waiting room between laps: where the student is in the quiz, the connection, their progress so far and, when
 * this device saw the whole lap, which questions they answered and which timed out (not whether they were right).
 */
export function WaitingScreen({
  offline,
  lap,
  totalLaps,
  snapshot,
  answered,
}: {
  offline: boolean;
  /** The lap just played (0 before the first). */
  lap: number;
  totalLaps: number;
  snapshot: RunRanking | null;
  /** Per question of the lap just played: answered (true) or missed (false); null when not known here. */
  answered: boolean[] | null;
}) {
  const next = lap + 1;
  const own = snapshot?.own ?? null;
  const missed = answered ? answered.filter((a) => !a).length : 0;
  return (
    <StudentLayout offline={offline}>
      <div className={`waiting-room ${lap === 0 ? "waiting-room--ready" : ""}`}>
        <div className="waiting-room__top">
          <span className="waiting-room__lap">
            {lap > 0
              ? `Lap ${lap} of ${totalLaps}`
              : `${totalLaps} lap${totalLaps === 1 ? "" : "s"}`}
          </span>
        </div>
        <ol className="lap-segments" aria-label={`${lap} of ${totalLaps} laps played`}>
          {Array.from({ length: totalLaps }, (_, i) => (
            <li key={i} className={i < lap ? "is-done" : i === lap ? "is-next" : ""} />
          ))}
        </ol>
        <span className="waiting-room__hourglass">
          <Glyph d={GLYPH.hourglass} size={34} />
        </span>
        <h1>
          {lap === 0
            ? "You're in. Get ready!"
            : next <= totalLaps
              ? `Lap ${next} starts soon`
              : "Your results are next"}
        </h1>
        {own && (
          <section className="waiting-progress" aria-labelledby="waiting-progress-title">
            <h2 id="waiting-progress-title">Your progress so far</h2>
            <dl>
              <div>
                <dt>Rank</dt>
                <dd>
                  {own.tied ? `Tied ${ordinal(own.rank)}` : `#${own.rank}`}
                  <small> of {snapshot?.studentCount}</small>
                </dd>
              </div>
              <div>
                <dt>Correct</dt>
                <dd>
                  {own.correct} of {own.total}
                </dd>
              </div>
            </dl>
          </section>
        )}
        {answered && answered.length > 0 && (
          <div className="lap-dots">
            <span className="lap-dots__label">Lap {lap}</span>
            <ol
              aria-label={`Lap ${lap}: ${answered.length - missed} answered, ${missed} missed (time ran out)`}
            >
              {answered.map((a, i) => (
                <li key={i} className={a ? "is-answered" : "is-missed"} />
              ))}
            </ol>
            <small>
              {missed === 0 ? "All answered" : `${missed} missed`} · results at the review
            </small>
          </div>
        )}
        <p className="waiting-room__note">
          {lap === 0
            ? "The quiz starts for everyone when your lecturer starts it. Keep this page open."
            : "It opens here on its own. Keep this page open."}
        </p>
      </div>
    </StudentLayout>
  );
}

export function FinalResultsScreen({
  result,
  offline,
  onReview,
  onDone,
}: {
  result: StudentResult | null;
  offline: boolean;
  onReview: () => void;
  onDone: () => void;
}) {
  const final = result?.status === "final";
  return (
    <StudentLayout
      offline={offline}
      action={
        <div className="result-actions">
          <Button
            onClick={onReview}
            disabled={!result?.answersReleased}
            {...clickAttr("quiz.review")}
          >
            Review answers
          </Button>
          <Button variant="ghost" onClick={onDone}>
            Done
          </Button>
        </div>
      }
    >
      <div className="results-screen final-results-screen">
        <header className="results-heading">
          <div>
            <span className="screen-kicker">
              {result ? `${result.courseCode} · ${result.title}` : "Quiz complete"}
            </span>
            <h1>{final ? "Final results" : "Your results so far"}</h1>
          </div>
          <span className="result-status-badge">{final ? "Final" : "Provisional"}</span>
        </header>
        {!final && (
          <p className="results-note" role="status">
            The quiz is still running, so ranks can change until your lecturer ends it.
          </p>
        )}
        {result ? (
          <>
            <HeroCard snapshot={result} title="Your rank" />
            {result.topics.length > 0 && (
              <Card className="topic-results-card">
                <h2>By topic</h2>
                {result.topics.map((topic) => (
                  <ProgressBar
                    key={topic.topic}
                    value={percent(topic.accuracy)}
                    label={topic.topic}
                  />
                ))}
              </Card>
            )}
            <RankingList snapshot={result} />
            {!result.answersReleased && (
              <p className="results-note">
                Answers appear for review when your lecturer releases them.
              </p>
            )}
          </>
        ) : (
          <p role="status">Loading your results.</p>
        )}
      </div>
    </StudentLayout>
  );
}

const answerState = (q: PlayReviewQuestion) =>
  q.correct === true ? "correct" : q.correct === false ? "incorrect" : "unanswered";

function optionText(q: PlayReviewQuestion, letter: string | null): string {
  if (!letter) return "No answer";
  const text = q.options["ABCD".indexOf(letter)];
  return text ? `${letter}. ${text}` : letter;
}

export function AnswerReviewScreen({
  questions,
  offline,
  result,
  onBack,
}: {
  questions: PlayReviewQuestion[];
  offline: boolean;
  result: StudentResult | null;
  onBack: () => void;
}) {
  const [open, setOpen] = useState<string | null>(null);
  return (
    <StudentLayout
      offline={offline}
      action={
        <Button variant="secondary" onClick={onBack}>
          Back to results
        </Button>
      }
    >
      <div className="results-screen answer-review-screen">
        <header className="review-heading">
          <span className="screen-kicker">Answer review</span>
          <h1>
            {result?.own ? `${result.own.correct} of ${result.own.total} correct` : "Answer review"}
          </h1>
          <p>Open a question to see its answer and explanation.</p>
        </header>
        <div className="review-list">
          {questions.map((q) => {
            const state = answerState(q);
            const expanded = open === q.id;
            return (
              <Card className={`question-review-card is-${state}`} key={q.id}>
                <button
                  className="review-card-toggle"
                  aria-expanded={expanded}
                  onClick={() => setOpen(expanded ? null : q.id)}
                >
                  <span className="review-question-number">{q.number}</span>
                  <span>
                    <small>
                      Lap {q.lap} · Question {q.number}
                    </small>
                    <strong>{q.text}</strong>
                  </span>
                  <span className="review-chevron">
                    <Icon name="arrowRight" />
                  </span>
                </button>
                <div className="review-card-meta">
                  {q.topic && <span className="topic-badge">{q.topic}</span>}
                  <span className={`answer-result is-${state}`}>
                    {state === "correct"
                      ? "Correct"
                      : state === "incorrect"
                        ? "Incorrect"
                        : "Unanswered"}
                  </span>
                </div>
                {expanded && (
                  <div className="review-card-body">
                    <p>Your answer: {optionText(q, q.answer)}</p>
                    <p>Correct answer: {optionText(q, q.correctAnswer)}</p>
                    {q.explanation && (
                      <div className="explanation-area">
                        <div>
                          <strong>Explanation</strong>
                        </div>
                        <p>{q.explanation}</p>
                      </div>
                    )}
                  </div>
                )}
              </Card>
            );
          })}
        </div>
      </div>
    </StudentLayout>
  );
}
