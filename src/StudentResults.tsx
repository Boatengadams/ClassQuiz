import { useEffect, useMemo, useState, type ReactNode } from "react";
import {
  AIBadge,
  Button,
  Card,
  Icon,
  LoadingSkeleton,
  OfflineBanner,
  OptionButton,
  ProgressBar,
  RankRow,
} from "./components/Foundation";
import { StudentLayout } from "./StudentEntryFlow";
import { RankingMockData, type ReviewQuestion } from "./data/rankingMockData";
import "./student-results.css";

export type FinalResultsState = "provisional" | "final" | "updated" | "waiting";
export type ExplanationState = "available" | "loading" | "unavailable" | "error";

export type ResultsSettings = {
  offline: boolean;
  rankingUpdating: boolean;
  tiedRank: boolean;
  ownRankOutsideTopTen: boolean;
  noRankingYet: boolean;
  finalResultsState: FinalResultsState;
  answersReleased: boolean;
  explanationState: ExplanationState;
};

function ResultStatusBadge({ label, kind = "neutral" }: { label: string; kind?: "neutral" | "success" | "warning" }) {
  return <span className={`result-status-badge is-${kind}`}><span />{label}</span>;
}

function RankChange({ change }: { change: number }) {
  const text = change > 0 ? `Up ${change}` : change < 0 ? `Down ${Math.abs(change)}` : "No change";
  return (
    <span className={`rank-change ${change > 0 ? "is-up" : change < 0 ? "is-down" : "is-same"}`}>
      {change === 0 ? <span aria-hidden="true">—</span> : <span className="rank-change-arrow"><Icon name="arrowRight" size={16} /></span>}
      {text}
    </span>
  );
}

function OwnRankCard({
  rank,
  tied,
  correct,
  total,
  time,
  change,
  updating,
}: {
  rank: number;
  tied: boolean;
  correct: number;
  total: number;
  time: string;
  change: number;
  updating?: boolean;
}) {
  return (
    <Card className="own-rank-card">
      <div className="own-rank-top">
        <span>Your rank</span>
        <RankChange change={change} />
      </div>
      {updating ? (
        <div className="rank-skeletons"><LoadingSkeleton /></div>
      ) : (
        <>
          <strong className="own-rank-number">{tied ? `Tied ${rank}th` : `#${rank}`}</strong>
          <span className="student-total">of {RankingMockData.studentCount} students</span>
          <div className="rank-stats">
            <div><strong>{correct} of {total}</strong><span>Correct answers</span></div>
            <div><strong>{time}</strong><span>Total time</span></div>
          </div>
        </>
      )}
    </Card>
  );
}

function RankingList({ ownRank, ownOutside }: { ownRank: number; ownOutside: boolean }) {
  const rows = RankingMockData.topTen.map((row) => {
    if (!ownOutside && row.rank === ownRank) {
      return { ...row, name: RankingMockData.signedInStudent.name, score: "5/6", time: "52.0 s", own: true };
    }
    return { ...row, own: false };
  });
  const podiumOrder = [rows[1], rows[0], rows[2]].filter(Boolean);
  return (
    <div className="ranking-list">
      <div className="ranking-podium" aria-label="Top three students">
        {podiumOrder.map((row) => (
          <div className={`podium-place is-rank-${row.rank}`} key={`podium-${row.rank}`}>
            <span className="podium-crown" aria-hidden="true" />
            <span className="podium-avatar">{row.name.split(" ").map((part) => part[0]).slice(0, 2).join("")}</span>
            <strong>{row.name}</strong>
            <small>{row.score} · {row.time}</small>
            <span className="podium-block">{row.rank}</span>
          </div>
        ))}
      </div>
      <div className="ranking-list-title"><h2>Top 10</h2><span>Correct · Time</span></div>
      <div className="ranking-rows">
        {rows.map((row) => <RankRow key={row.rank} rank={row.rank} name={row.name} score={row.score} time={row.time} own={row.own} />)}
        {ownOutside && (
          <>
            <div className="pinned-divider"><span>Your position</span></div>
            <RankRow rank={ownRank} name={RankingMockData.signedInStudent.name} score="5/6" time="58.4 s" own />
          </>
        )}
      </div>
    </div>
  );
}

function RankingEmptyState() {
  return (
    <div className="result-empty-state">
      <span><Icon name="chart" /></span>
      <strong>Your ranking will appear shortly</strong>
      <p>We’re waiting for the latest classroom results.</p>
    </div>
  );
}

export function LapRankingScreen({
  lap,
  settings,
  onCountdownComplete,
}: {
  lap: number;
  settings: ResultsSettings;
  onCountdownComplete: () => void;
}) {
  const [seconds, setSeconds] = useState(15);
  const result = RankingMockData.signedInStudent.laps[Math.min(lap, RankingMockData.signedInStudent.laps.length - 1)];
  const ownRank = settings.ownRankOutsideTopTen || settings.tiedRank ? 12 : result.rank;

  useEffect(() => {
    const timer = window.setInterval(() => {
      setSeconds((current) => {
        if (current <= 1) {
          window.clearInterval(timer);
          window.setTimeout(onCountdownComplete, 0);
          return 0;
        }
        return current - 1;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [onCountdownComplete]);

  return (
    <StudentLayout offline={settings.offline}>
      <div className="results-screen lap-results-screen">
        <header className="results-heading">
          <div><span className="screen-kicker">Lap ranking</span><h1>Lap {lap + 1} complete</h1></div>
          {settings.rankingUpdating && <ResultStatusBadge label="Updating" kind="warning" />}
        </header>
        {settings.offline && <p className="last-updated"><Icon name="wifiOff" size={16} />Last updated just before going offline</p>}
        {settings.noRankingYet ? (
          <RankingEmptyState />
        ) : (
          <>
            <OwnRankCard
              rank={ownRank}
              tied={settings.tiedRank}
              correct={result.correct}
              total={result.total}
              time={result.time}
              change={settings.tiedRank ? 0 : settings.ownRankOutsideTopTen ? -1 : result.change}
              updating={settings.rankingUpdating}
            />
            {!settings.rankingUpdating && <RankingList ownRank={ownRank} ownOutside={settings.ownRankOutsideTopTen || settings.tiedRank} />}
          </>
        )}
        {settings.rankingUpdating && <div className="ranking-loading-list"><LoadingSkeleton /><LoadingSkeleton /></div>}
        <div className="next-lap-countdown">
          <div><strong>Next lap starts in {seconds} s</strong><span>No skip · Starts automatically</span></div>
          <ProgressBar value={(seconds / 15) * 100} />
        </div>
      </div>
    </StudentLayout>
  );
}

function UpdatedRankBanner() {
  return (
    <div className="banner banner--info result-info-banner">
      <Icon name="info" />
      <span><strong>Your rank was updated</strong><small>14th to 12th after late answers arrived.</small></span>
    </div>
  );
}

function ConnectionWaiting() {
  return (
    <div className="connection-waiting">
      <OfflineBanner />
      <div><Icon name="wifiOff" /><span><strong>Answers saved</strong><small>Your rank will appear when you reconnect.</small></span></div>
    </div>
  );
}

export function FinalResultsScreen({
  settings,
  onReview,
  onDone,
}: {
  settings: ResultsSettings;
  onReview: () => void;
  onDone: () => void;
}) {
  const result = RankingMockData.signedInStudent.final;
  const stateLabel = settings.finalResultsState === "provisional" ? "Provisional" : settings.finalResultsState === "final" ? "Final" : settings.finalResultsState === "updated" ? "Updated" : "Waiting";
  return (
    <StudentLayout offline={settings.offline} action={<div className="result-actions">{!settings.answersReleased && <p className="review-helper"><Icon name="info" size={16} />Answers appear when your host releases them.</p>}<Button onClick={onReview} disabled={!settings.answersReleased}>Review answers</Button><Button variant="ghost" onClick={onDone}>Done</Button></div>}>
      <div className="results-screen final-results-screen">
        <header className="results-heading">
          <div><span className="screen-kicker">Quiz complete</span><h1>Final results</h1></div>
          <ResultStatusBadge label={stateLabel} kind={settings.finalResultsState === "final" ? "success" : "warning"} />
        </header>
        {settings.finalResultsState === "provisional" && <p className="provisional-note"><Icon name="refresh" size={16} />Final ranking appears in a moment.</p>}
        {settings.finalResultsState === "updated" && <UpdatedRankBanner />}
        {settings.finalResultsState === "waiting" ? <ConnectionWaiting /> : (
          <>
            <OwnRankCard rank={settings.tiedRank ? 12 : result.rank} tied={settings.tiedRank} correct={result.correct} total={result.total} time={result.time} change={result.change} />
            <RankingList ownRank={settings.ownRankOutsideTopTen ? 12 : result.rank} ownOutside={settings.ownRankOutsideTopTen || result.rank > 10} />
          </>
        )}
      </div>
    </StudentLayout>
  );
}

type ReviewFilter = "all" | "wrong" | "unanswered";

export function FilterChips({ value, onChange }: { value: ReviewFilter; onChange: (filter: ReviewFilter) => void }) {
  return (
    <div className="filter-chips" role="group" aria-label="Filter reviewed questions">
      {(["all", "wrong", "unanswered"] as const).map((filter) => (
        <button className={value === filter ? "is-active" : ""} onClick={() => onChange(filter)} key={filter}>
          {filter[0].toUpperCase() + filter.slice(1)}
        </button>
      ))}
    </div>
  );
}

function ExplanationError({ onRetry }: { onRetry: () => void }) {
  return (
    <div className="review-error-state">
      <Icon name="warning" />
      <strong>Explanation unavailable</strong>
      <p>Something went wrong while preparing this explanation.</p>
      <Button variant="secondary" onClick={onRetry}><Icon name="refresh" size={18} />Retry</Button>
    </div>
  );
}

export function QuestionReviewCard({
  question,
  explanationState,
}: {
  question: ReviewQuestion;
  explanationState: ExplanationState;
}) {
  const [open, setOpen] = useState(false);
  const [retrying, setRetrying] = useState(false);
  const stateText = question.correct === true ? "Correct" : question.correct === false ? "Incorrect" : "Unanswered";
  return (
    <Card className={`question-review-card is-${question.correct === true ? "correct" : question.correct === false ? "incorrect" : "unanswered"}`}>
      <button className="review-card-toggle" onClick={() => setOpen((current) => !current)} aria-expanded={open}>
        <span className="review-question-number">{question.number}</span>
        <span><small>Question {question.number}</small><strong>{question.text}</strong></span>
        <span className="review-chevron"><Icon name="arrowRight" size={20} /></span>
      </button>
      <div className="review-card-meta">
        <span className="topic-badge">{question.topic}</span>
        <span className={`answer-result is-${question.correct === true ? "correct" : question.correct === false ? "incorrect" : "unanswered"}`}>
          <Icon name={question.correct === true ? "check" : question.correct === false ? "close" : "warning"} size={16} />{stateText}
        </span>
      </div>
      {open && (
        <div className="review-card-body">
          {question.answer ? (
            <div className="review-option">
              <span>{question.correct ? "Your answer · Correct" : "Your answer · Incorrect"}</span>
              <OptionButton letter="A" state={question.correct ? "correct" : "incorrect"}>{question.answer}</OptionButton>
            </div>
          ) : (
            <div className="no-answer-message"><Icon name="warning" /><span><strong>No answer</strong><small>Time ran out.</small></span></div>
          )}
          {question.answer !== question.correctAnswer && (
            <div className="review-option">
              <span>Correct answer</span>
              <OptionButton letter="B" state="correct">{question.correctAnswer}</OptionButton>
            </div>
          )}
          {explanationState === "loading" && <div className="explanation-loading"><LoadingSkeleton /></div>}
          {explanationState === "error" && !retrying && <ExplanationError onRetry={() => setRetrying(true)} />}
          {explanationState === "error" && retrying && <div className="explanation-loading"><LoadingSkeleton /></div>}
          {explanationState === "available" && (
            <div className="explanation-area">
              <div><AIBadge /><strong>AI explanation</strong></div>
              <p>{question.explanation}</p>
              <small><Icon name="check" size={14} />Approved by your host</small>
            </div>
          )}
        </div>
      )}
    </Card>
  );
}

function ReviewNotReleased() {
  return (
    <div className="result-empty-state">
      <span><Icon name="inbox" /></span>
      <strong>Answers aren’t released yet</strong>
      <p>Your host will make the review available after the quiz.</p>
    </div>
  );
}

export function AnswerReviewScreen({ settings }: { settings: ResultsSettings }) {
  const [filter, setFilter] = useState<ReviewFilter>("all");
  const filteredQuestions = useMemo(() => RankingMockData.reviews.filter((question) => {
    if (filter === "wrong") return question.correct === false;
    if (filter === "unanswered") return question.correct === null;
    return true;
  }), [filter]);
  return (
    <StudentLayout offline={settings.offline}>
      <div className="results-screen answer-review-screen">
        <header className="review-heading">
          <span className="screen-kicker">Answer review</span>
          <h1>5 of 6 correct</h1>
          <p>Expand a question to see its answer and explanation.</p>
        </header>
        {!settings.answersReleased ? <ReviewNotReleased /> : (
          <>
            <FilterChips value={filter} onChange={setFilter} />
            <div className="review-list">
              {filteredQuestions.map((question) => <QuestionReviewCard key={question.id} question={question} explanationState={settings.explanationState} />)}
            </div>
          </>
        )}
      </div>
    </StudentLayout>
  );
}
