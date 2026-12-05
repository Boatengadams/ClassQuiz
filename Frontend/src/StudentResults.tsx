import { useEffect, useState } from "react";
import { Button, Card, Icon, ProgressBar, RankRow } from "./components/Foundation";
import { StudentLayout } from "./StudentEntryFlow";
import { formatDuration, ordinal, percent } from "./api/play";
import type { PlayReviewQuestion, RunRanking, RunRankRow, StudentResult } from "./api/types";
import "./student-results.css";

function initials(name: string): string {
  return name
    .split(/\s+/)
    .filter(Boolean)
    .map((part) => part[0])
    .slice(0, 2)
    .join("")
    .toUpperCase();
}

function OwnRankCard({ snapshot }: { snapshot: RunRanking }) {
  const own = snapshot.own;
  if (!own) {
    return (
      <Card className="own-rank-card">
        <div className="own-rank-top">
          <span>Your rank</span>
        </div>
        <strong className="own-rank-number">–</strong>
        <span className="student-total">Answer a question to get a rank.</span>
      </Card>
    );
  }
  return (
    <Card className="own-rank-card">
      <div className="own-rank-top">
        <span>Your rank</span>
        {own.change !== 0 && (
          <span className={`rank-change ${own.change > 0 ? "is-up" : "is-down"}`}>
            {own.change > 0 ? `Up ${own.change}` : `Down ${-own.change}`}
          </span>
        )}
      </div>
      <strong className="own-rank-number">
        {own.tied ? `Tied ${ordinal(own.rank)}` : `#${own.rank}`}
      </strong>
      <span className="student-total">of {snapshot.studentCount} students</span>
      <div className="rank-stats">
        <div>
          <strong>
            {own.correct} of {own.total}
          </strong>
          <span>Correct answers</span>
        </div>
        <div>
          <strong>{formatDuration(own.totalTimeMs)}</strong>
          <span>Total time</span>
        </div>
      </div>
    </Card>
  );
}

function RankingList({ snapshot }: { snapshot: RunRanking }) {
  const rows = snapshot.topTen.slice(0, 10);
  if (!rows.length) return null;
  const podium = [rows[1], rows[0], rows[2]].filter((row): row is RunRankRow => Boolean(row));
  return (
    <div className="ranking-list">
      <div className="ranking-podium" aria-label="Top three students">
        {podium.map((row) => (
          <div
            className={`podium-place is-rank-${Math.min(row.rank, 3)}`}
            key={`${row.rank}-${row.displayName}`}
          >
            <span className="podium-crown" />
            <span className="podium-avatar">{initials(row.displayName)}</span>
            <strong>{row.displayName}</strong>
            <small>
              {row.correct}/{row.total} · {formatDuration(row.totalTimeMs)}
            </small>
            <span className="podium-block">{row.rank}</span>
          </div>
        ))}
      </div>
      <div className="ranking-list-title">
        <h2>Top 10</h2>
        <span>Correct · Time</span>
      </div>
      <div className="ranking-rows">
        {rows.map((row, index) => (
          <RankRow
            key={`${row.rank}-${index}`}
            rank={row.rank}
            name={row.displayName}
            score={`${row.correct}/${row.total}`}
            time={formatDuration(row.totalTimeMs)}
            own={row.own}
          />
        ))}
      </div>
    </div>
  );
}

/** Between laps: the ranking for a few seconds, then the wait for the next lap. */
export function LapRankingScreen({
  lap,
  snapshot,
  offline,
  onCountdownComplete,
}: {
  lap: number;
  snapshot: RunRanking | null;
  offline: boolean;
  onCountdownComplete: () => void;
}) {
  const [seconds, setSeconds] = useState(15);
  useEffect(() => {
    const timer = window.setInterval(
      () =>
        setSeconds((current) => {
          if (current <= 1) {
            window.clearInterval(timer);
            window.setTimeout(onCountdownComplete, 0);
            return 0;
          }
          return current - 1;
        }),
      1000,
    );
    return () => window.clearInterval(timer);
  }, [onCountdownComplete]);
  return (
    <StudentLayout offline={offline}>
      <div className="results-screen lap-results-screen">
        <header className="results-heading">
          <div>
            <span className="screen-kicker">Lap ranking</span>
            <h1>Lap {lap} complete</h1>
          </div>
          {snapshot?.status === "provisional" && (
            <span className="result-status-badge">Provisional</span>
          )}
        </header>
        {snapshot ? (
          <>
            <OwnRankCard snapshot={snapshot} />
            <RankingList snapshot={snapshot} />
          </>
        ) : (
          <div className="result-empty-state">
            <span>
              <Icon name="chart" />
            </span>
            <strong>Your ranking will appear shortly</strong>
            <p>We're waiting for the latest class results.</p>
          </div>
        )}
        <div className="next-lap-countdown">
          <div>
            <strong>Continuing in {seconds} s</strong>
            <span>The next lap opens when your lecturer unlocks it</span>
          </div>
          <ProgressBar value={(seconds / 15) * 100} />
        </div>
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
          <Button onClick={onReview} disabled={!result?.answersReleased}>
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
            <OwnRankCard snapshot={result} />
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
