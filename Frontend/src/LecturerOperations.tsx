import { useEffect, useState } from "react";
import { Button, Card, Icon, ProgressBar, StatCard } from "./components/Foundation";
import type { AttendanceFormat, Course, LectureSession, Quiz, QuizReport, Session, SessionState } from "./api/types";
import { createSession, endSession, getSessionState, removeParticipant, unlockLap } from "./api/sessions";
import { getLiveResults } from "./api/results";
import { listCourses } from "./api/courses";
import { defaultRange, downloadAttendance, getQuizReport, listCourseRuns, percent, rangeProblem, reportErrorMessage, saveName, seconds } from "./api/reports";
import LiveLecture from "./lecturer/LiveLecture";
import { generate } from "lean-qr";
import { toSvgPath } from "lean-qr/extras/svg";
import { clickAttr } from "./observability/analytics";

type SessionView="list"|"setup"|"live";
function SessionQrCode({pin}:{pin:string}){
  // Encodes the app's address: scanning opens ClassQuiz, where the student types the PIN shown beside it.
  const code = generate(`${window.location.origin}/`);
  return (
    <svg
      className="session-qr-code"
      viewBox={`-4 -4 ${code.size + 8} ${code.size + 8}`}
      role="img"
      aria-label={`QR code to open ClassQuiz and join with PIN ${pin}`}
      shapeRendering="crispEdges"
    >
      {/* Always dark modules on a white quiet zone: inverted (light-on-dark) codes fail on some scanners. */}
      <rect x={-4} y={-4} width={code.size + 8} height={code.size + 8} fill="#ffffff" />
      <path d={toSvgPath(code)} fill="#000000" />
    </svg>
  );
}
/** Live lecture control (F8): `quizzes` is the old PIN-era list; the live screen loads the course's quizzes. */
export function SessionsScreen(_props: { quizzes: Quiz[] }) {
  return <LiveLecture />;
}
/** Reports (F10): the attendance export for the allowance office and the report of a quiz run. */
export function ReportsScreen() {
  const [courses, setCourses] = useState<Course[] | null>(null);
  const [coursesError, setCoursesError] = useState("");
  const [courseId, setCourseId] = useState("");

  const initial = defaultRange();
  const [from, setFrom] = useState(initial.from);
  const [to, setTo] = useState(initial.to);
  const [format, setFormat] = useState<AttendanceFormat>("xlsx");
  const [exporting, setExporting] = useState(false);
  const [exportError, setExportError] = useState("");
  const [exported, setExported] = useState("");

  const [runs, setRuns] = useState<LectureSession[] | null>(null);
  const [runId, setRunId] = useState("");
  const [report, setReport] = useState<QuizReport | null>(null);
  const [reportBusy, setReportBusy] = useState(false);
  const [reportError, setReportError] = useState("");

  useEffect(() => {
    let live = true;
    listCourses()
      .then((list) => {
        if (!live) return;
        setCourses(list);
        setCourseId((current) => current || list[0]?.id || "");
      })
      .catch((e) => live && setCoursesError(reportErrorMessage(e)));
    return () => {
      live = false;
    };
  }, []);

  useEffect(() => {
    setRuns(null);
    setRunId("");
    setReport(null);
    setReportError("");
    setExportError("");
    setExported("");
    if (!courseId) return;
    let live = true;
    listCourseRuns(courseId)
      .then((list) => {
        if (!live) return;
        setRuns(list);
        setRunId(list[0]?.runId ?? "");
      })
      .catch((e) => live && setReportError(reportErrorMessage(e)));
    return () => {
      live = false;
    };
  }, [courseId]);

  useEffect(() => {
    setReport(null);
    if (!runId) return;
    let live = true;
    setReportBusy(true);
    setReportError("");
    getQuizReport(runId)
      .then((r) => live && setReport(r))
      .catch((e) => live && setReportError(reportErrorMessage(e)))
      .finally(() => live && setReportBusy(false));
    return () => {
      live = false;
    };
  }, [runId]);

  const problem = rangeProblem(from, to);
  const course = courses?.find((c) => c.id === courseId);

  async function download() {
    if (!courseId || problem) return;
    setExporting(true);
    setExportError("");
    setExported("");
    try {
      const file = await downloadAttendance(courseId, from, to, format);
      const name = saveName(file, `attendance-${from}-${to}.${format}`);
      const link = document.createElement("a");
      link.href = URL.createObjectURL(file.blob);
      link.download = name;
      document.body.appendChild(link);
      link.click();
      link.remove();
      setTimeout(() => URL.revokeObjectURL(link.href), 1000);
      setExported(`Downloaded ${name}.`);
    } catch (e) {
      setExportError(reportErrorMessage(e));
    } finally {
      setExporting(false);
    }
  }

  return (
    <div className="reports-screen">
      <header className="lecturer-page-heading">
        <div>
          <span className="screen-kicker">Attendance and results</span>
          <h1>Reports</h1>
          <p>Download attendance for the allowance office and review how a quiz went.</p>
        </div>
      </header>

      {coursesError ? (
        <div className="library-state is-error" role="alert">
          <span><Icon name="chart" /></span>
          <h2>Courses didn't load</h2>
          <p>{coursesError}</p>
        </div>
      ) : courses === null ? (
        <p className="report-note" aria-live="polite">Loading courses…</p>
      ) : courses.length === 0 ? (
        <div className="library-state">
          <span><Icon name="chart" /></span>
          <h2>No courses yet</h2>
          <p>Add a course and its register first. Reports appear once lectures have run.</p>
        </div>
      ) : (
        <>
          <div className="report-filter report-course">
            <label>
              <span>Course</span>
              <select value={courseId} onChange={(e) => setCourseId(e.currentTarget.value)}>
                {courses.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.code} – {c.title} ({c.term})
                  </option>
                ))}
              </select>
            </label>
            <span>{course ? `${course.studentCount} students on the register` : ""}</span>
          </div>

          <Card className="report-export-card">
            <div className="section-title-row">
              <h2>Attendance export</h2>
              <span>Dates in UTC</span>
            </div>
            <p className="report-note">
              One row per student on the register and one column per lecture in the period: present, absent,
              flagged or excused, with "(manual)" for marks you set. Excused lectures don't count against the
              percentage.
            </p>
            <div className="report-export-form">
              <label>
                <span>From</span>
                <input type="date" value={from} max={to || undefined} onChange={(e) => setFrom(e.currentTarget.value)} />
              </label>
              <label>
                <span>To</span>
                <input type="date" value={to} min={from || undefined} onChange={(e) => setTo(e.currentTarget.value)} />
              </label>
              <fieldset className="report-format">
                <legend>Format</legend>
                {(["xlsx", "csv"] as const).map((f) => (
                  <label key={f}>
                    <input type="radio" name="report-format" value={f} checked={format === f} onChange={() => setFormat(f)} />
                    <span>{f === "xlsx" ? "Excel (.xlsx)" : "CSV"}</span>
                  </label>
                ))}
              </fieldset>
              <Button
                disabled={!courseId || !!problem || exporting}
                onClick={() => void download()}
                {...clickAttr("report.export")}
              >
                <Icon name="chart" size={18} />
                {exporting ? "Preparing…" : "Download attendance"}
              </Button>
            </div>
            {problem && <p className="report-note is-error">{problem}</p>}
            {exportError && <p className="report-note is-error" role="alert">{exportError}</p>}
            {exported && <p className="report-note" role="status">{exported}</p>}
          </Card>

          <section className="report-quiz" aria-labelledby="quiz-report-title">
            <div className="section-title-row">
              <h2 id="quiz-report-title">Quiz report</h2>
              <span>Counts only the questions each student was served</span>
            </div>
            {runs === null && !reportError ? (
              <p className="report-note" aria-live="polite">Loading quiz runs…</p>
            ) : runs && runs.length === 0 ? (
              <div className="library-state">
                <span><Icon name="chart" /></span>
                <h2>No quiz runs yet</h2>
                <p>Open a lecture with a quiz in this course. Its report shows here once students have played.</p>
              </div>
            ) : (
              runs && (
                <div className="report-filter">
                  <label>
                    <span>Lecture</span>
                    <select value={runId} onChange={(e) => setRunId(e.currentTarget.value)}>
                      {runs.map((s) => (
                        <option key={s.id} value={s.runId ?? ""}>
                          {runLabel(s)}
                        </option>
                      ))}
                    </select>
                  </label>
                  <span aria-live="polite">{reportBusy ? "Loading report…" : report ? `${report.title}, ${report.status === "live" ? "still running" : "ended"}` : ""}</span>
                </div>
              )
            )}
            {reportError && <p className="report-note is-error" role="alert">{reportError}</p>}
            {report && <QuizReportView report={report} />}
          </section>
        </>
      )}
    </div>
  );
}

function runLabel(s: LectureSession): string {
  const when = new Date(s.opensAt).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
  return `${when} – ${s.quizTitle ?? "Quiz"} (${s.venueName})`;
}

function QuizReportView({ report }: { report: QuizReport }) {
  const hardest = [...report.questions].sort((a, b) => a.correctShare - b.correctShare);
  if (report.participants === 0) {
    return (
      <div className="library-state">
        <span><Icon name="chart" /></span>
        <h2>No answers yet</h2>
        <p>{report.checkedIn} students checked in, but nobody has answered a question in this quiz.</p>
      </div>
    );
  }
  return (
    <>
      <div className="report-stat-grid">
        <StatCard label="Checked in" value={String(report.checkedIn)} detail="Present at the lecture" />
        <StatCard label="Played" value={String(report.participants)} detail="Answered at least one question" />
        <StatCard label="Average accuracy" value={`${percent(report.averageAccuracy)}%`} detail="Of questions served" />
        <StatCard label="Average answer time" value={seconds(report.averageTimeMs)} detail="Answered questions" />
      </div>
      <div className="report-grid">
        <Card className="topic-performance-card">
          <div className="section-title-row"><h2>Accuracy by topic</h2><span>Correct answers</span></div>
          <div className="topic-bars">
            {report.topics.map((t) => (
              <div key={t.topic}>
                <div><span>{t.topic}</span><strong>{percent(t.accuracy)}%</strong></div>
                <ProgressBar value={percent(t.accuracy)} />
              </div>
            ))}
          </div>
        </Card>
        <Card className="lap-performance-card">
          <div className="section-title-row"><h2>Lap performance</h2><span>{report.laps.length} {report.laps.length === 1 ? "lap" : "laps"}</span></div>
          <div className="lap-bars">
            {report.laps.map((x) => (
              <div key={x.lap}>
                <span style={{ height: `${percent(x.accuracy)}%` }} />
                <strong>Lap {x.lap}</strong>
                <small>{percent(x.accuracy)}%</small>
              </div>
            ))}
          </div>
        </Card>
      </div>
      <Card className="question-insights-card">
        <div className="section-title-row"><h2>Questions</h2><span>Hardest first</span></div>
        <div className="insight-list">
          {hardest.map((q, i) => (
            <div key={q.questionId}>
              <span className="insight-rank">{i + 1}</span>
              <span>
                <strong>{q.text}</strong>
                <small>
                  Lap {q.lap}{q.topic ? `, ${q.topic}` : ""}. Served to {q.served}, answered by {q.answered}
                  {q.timedOut ? `, ${q.timedOut} ran out of time` : ""}. Picks: A {q.optionCounts.A}, B {q.optionCounts.B}, C {q.optionCounts.C}, D {q.optionCounts.D}
                  {q.correct ? ` (correct: ${q.correct})` : ""}.
                </small>
              </span>
              <span>{percent(q.correctShare)}% correct</span>
            </div>
          ))}
        </div>
      </Card>
      <Card className="report-ranking-card">
        <div className="section-title-row"><h2>Ranking</h2><span>Most correct, then fastest</span></div>
        <div className="report-table-wrap">
          <table className="report-ranking">
            <thead>
              <tr><th scope="col">Rank</th><th scope="col">Name</th><th scope="col">Index number</th><th scope="col">Correct</th><th scope="col">Time</th></tr>
            </thead>
            <tbody>
              {report.ranking.map((r) => (
                <tr key={r.indexNumber}>
                  <td>{r.rank}</td>
                  <td>{r.displayName}</td>
                  <td>{r.indexNumber}</td>
                  <td>{r.correct} of {r.total}</td>
                  <td>{seconds(r.totalTimeMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>
    </>
  );
}
