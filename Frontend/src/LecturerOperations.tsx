import { useEffect, useState } from "react";
import { Button, Card, Icon, ProgressBar, StatCard } from "./components/Foundation";
import type { Quiz, Session, SessionReport, SessionState } from "./api/types";
import { createSession, endSession, getSessionState, removeParticipant, unlockLap } from "./api/sessions";
import { getLiveResults, getSessionReport } from "./api/results";
import { toCsv } from "./auth";
import LiveLecture from "./lecturer/LiveLecture";
import { generate } from "lean-qr";
import { toSvgPath } from "lean-qr/extras/svg";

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
export function ReportsScreen(){
 const [pin,setPin]=useState("");const [report,setReport]=useState<SessionReport|null>(null);const [error,setError]=useState("");const [busy,setBusy]=useState(false);
 function exportReport() {
  if (!report) return;
  // toCsv quotes every cell and neutralises cells that start like a formula (= + - @ tab CR).
  const csv = toCsv([["Topic", "Accuracy"], ...report.topics.map((x) => [x.topic, `${x.accuracy}%`])]);
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([csv], { type: "text/csv" }));
  link.download = "class-quiz-report.csv";
  link.click();
  URL.revokeObjectURL(link.href);
 }
 return <div className="reports-screen"><header className="lecturer-page-heading"><div><span className="screen-kicker">Learning insights</span><h1>Reports</h1><p>Review participation, accuracy and topics that need attention.</p></div><Button variant="secondary" disabled={!report} onClick={exportReport}><Icon name="chart" size={18}/>Export CSV</Button></header><div className="report-filter"><label><span>Session PIN</span><input inputMode="numeric" value={pin} onChange={e=>setPin(e.currentTarget.value.replace(/\D/g,"").slice(0,6))}/></label><Button disabled={pin.length!==6||busy} onClick={()=>{setBusy(true);setError("");void getSessionReport(pin).then(setReport).catch(e=>setError(e instanceof Error?e.message:"Could not load report.")).finally(()=>setBusy(false));}}>{busy?"Loading":"Load report"}</Button><span>{report?`Showing results for ${report.title}`:"Enter a session PIN to load results."}</span></div>{error&&<p role="alert">{error}</p>}{report?<><div className="report-stat-grid"><StatCard label="Participants" value={String(report.aggregate.participants)} detail="Completed session"/><StatCard label="Average accuracy" value={`${report.aggregate.averageAccuracy}%`} detail="Across participants"/><StatCard label="Average response time" value={report.aggregate.averageResponseTime} detail="All questions"/><StatCard label="Sessions" value={String(report.aggregate.sessions)} detail={report.title}/></div><div className="report-grid"><Card className="topic-performance-card"><div className="section-title-row"><h2>Accuracy by topic</h2><span>Correct answers</span></div><div className="topic-bars">{report.topics.map(t=><div key={t.topic}><div><span>{t.topic}</span><strong>{t.accuracy}%</strong></div><ProgressBar value={t.accuracy}/></div>)}</div></Card><Card className="lap-performance-card"><div className="section-title-row"><h2>Lap performance</h2><span>{report.laps.length} laps</span></div><div className="lap-bars">{report.laps.map(x=><div key={x.lap}><span style={{height:`${x.accuracy}%`}}/><strong>Lap {x.lap}</strong><small>{x.accuracy}%</small></div>)}</div></Card></div><Card className="question-insights-card"><div className="section-title-row"><h2>Question insights</h2><span>Needs review</span></div><div className="insight-list">{report.questions.map((q,i)=><div key={`${q.text}-${i}`}><span className="insight-rank">{i+1}</span><span><strong>{q.text}</strong><small>{q.topic} · {q.incorrectPercent}% incorrect</small></span><span>{100-q.incorrectPercent}% correct</span></div>)}</div></Card></>:<div className="library-state"><span><Icon name="chart"/></span><h2>No report selected</h2><p>Enter a session PIN to view its results.</p></div>}</div>;
}
