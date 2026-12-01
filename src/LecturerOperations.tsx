import { useEffect, useMemo, useState } from "react";
import { Button, Card, Icon, ProgressBar, StatCard } from "./components/Foundation";
import type { LecturerQuiz } from "./data/lecturerMockData";

type SessionView = "list" | "setup" | "live";
type LiveState = "waiting" | "running" | "ended";

const recentSessions = [
  { id: "s1", title: "Cell Biology · Group A", quiz: "Cell Biology Challenge", date: "Today, 09:00", participants: 487, status: "Complete" },
  { id: "s2", title: "Genetics revision", quiz: "Genetics Review", date: "Yesterday, 14:30", participants: 362, status: "Complete" },
  { id: "s3", title: "Lab safety induction", quiz: "Laboratory Safety", date: "May 18, 11:00", participants: 198, status: "Complete" },
];

function SessionQrCode({ pin }: { pin: string }) {
  const size = 21;
  const digits = pin.padEnd(6, "0").split("").map(Number);
  function inFinder(x: number, y: number, originX: number, originY: number) {
    const localX = x - originX;
    const localY = y - originY;
    if (localX < 0 || localX > 6 || localY < 0 || localY > 6) return false;
    return localX === 0 || localX === 6 || localY === 0 || localY === 6 || (localX >= 2 && localX <= 4 && localY >= 2 && localY <= 4);
  }
  const cells = Array.from({ length: size * size }, (_, index) => {
    const x = index % size;
    const y = Math.floor(index / size);
    const finder = inFinder(x, y, 0, 0) || inFinder(x, y, 14, 0) || inFinder(x, y, 0, 14);
    const reserved = (x < 8 && y < 8) || (x > 12 && y < 8) || (x < 8 && y > 12);
    const data = !reserved && ((x * 3 + y * 5 + digits[(x + y) % digits.length]) % 4 < 2);
    return finder || data ? { x, y } : null;
  }).filter(Boolean) as { x: number; y: number }[];
  return (
    <svg className="session-qr-code" viewBox="0 0 21 21" role="img" aria-label={`QR code preview for session PIN ${pin}`} shapeRendering="crispEdges">
      {cells.map((cell) => <rect key={`${cell.x}-${cell.y}`} x={cell.x} y={cell.y} width="1" height="1" fill="currentColor" />)}
    </svg>
  );
}

export function SessionsScreen({ quizzes }: { quizzes: LecturerQuiz[] }) {
  const readyQuizzes = quizzes.filter((quiz) => quiz.status === "Ready");
  const [view, setView] = useState<SessionView>("list");
  const [selectedQuizId, setSelectedQuizId] = useState(readyQuizzes[0]?.id ?? quizzes[0]?.id ?? "");
  const [sessionName, setSessionName] = useState("Morning class");
  const [liveState, setLiveState] = useState<LiveState>("waiting");
  const [lap, setLap] = useState(1);
  const [lapSeconds, setLapSeconds] = useState(8);
  const [sessionPin, setSessionPin] = useState("123456");
  const [editingPin, setEditingPin] = useState(false);
  const [copied, setCopied] = useState(false);
  const selectedQuiz = quizzes.find((quiz) => quiz.id === selectedQuizId);
  const totalLaps = selectedQuiz?.laps ?? 4;

  useEffect(() => {
    if (liveState !== "running") return;
    const timer = window.setInterval(() => {
      setLapSeconds((current) => {
        if (current > 1) return current - 1;
        if (lap < totalLaps) {
          setLap((currentLap) => currentLap + 1);
          return 8;
        }
        setLiveState("ended");
        return 0;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [liveState, lap, totalLaps]);

  function copyPin() {
    void navigator.clipboard?.writeText(sessionPin);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1600);
  }

  function updatePin(value: string) {
    setSessionPin(value.replace(/\D/g, "").slice(0, 6));
  }

  if (view === "setup") {
    return (
      <div className="session-setup-screen">
        <header className="lecturer-page-heading"><div><span className="screen-kicker">Session setup</span><h1>Start a live session</h1><p>Choose a ready quiz and prepare the room.</p></div><Button variant="ghost" onClick={() => setView("list")}>Cancel</Button></header>
        <Card className="session-setup-card">
          <label><span>Session name</span><input value={sessionName} onChange={(event) => setSessionName(event.currentTarget.value)} /></label>
          <label><span>Quiz</span><select value={selectedQuizId} onChange={(event) => setSelectedQuizId(event.currentTarget.value)}>{quizzes.map((quiz) => <option value={quiz.id} key={quiz.id}>{quiz.title} · {quiz.status}</option>)}</select></label>
          <label><span>Student join code</span><input value={sessionPin} onChange={(event) => updatePin(event.currentTarget.value)} inputMode="numeric" maxLength={6} aria-invalid={sessionPin.length !== 6} /><small>Use any six-digit code. You can edit it later.</small>{sessionPin.length !== 6 && <small className="session-field-error"><Icon name="warning" size={15} />Enter all 6 digits.</small>}</label>
          {selectedQuiz && <div className="selected-quiz-summary"><Icon name="quiz" /><span><strong>{selectedQuiz.title}</strong><small>{selectedQuiz.questions.length} questions · {selectedQuiz.laps} laps · {selectedQuiz.defaultSeconds}s default</small></span></div>}
          <Button disabled={!selectedQuizId || !sessionName.trim() || sessionPin.length !== 6} onClick={() => { setLiveState("waiting"); setLap(1); setLapSeconds(8); setView("live"); }}>Create session</Button>
        </Card>
      </div>
    );
  }

  if (view === "live") {
    const participants = liveState === "waiting" ? 184 : 487;
    return (
      <div className="live-control-screen">
        <header className="lecturer-page-heading"><div><span className="screen-kicker">Live control</span><h1>{sessionName}</h1><p>{selectedQuiz?.title ?? "Selected quiz"}</p></div><span className={`live-state-pill is-${liveState}`}><span />{liveState === "waiting" ? "Waiting room" : liveState === "running" ? "Live" : "Ended"}</span></header>
        <div className="live-hero-grid">
          <Card className="session-access-card">
            <div className="session-pin-card">
              <span>Student join code</span>
              {editingPin ? <input value={sessionPin} onChange={(event) => updatePin(event.currentTarget.value)} inputMode="numeric" maxLength={6} aria-label="Edit six-digit session code" /> : <strong>{sessionPin}</strong>}
              <div>{editingPin ? <><button disabled={sessionPin.length !== 6} onClick={() => setEditingPin(false)}><Icon name="check" size={18} />Save code</button></> : <><button onClick={copyPin}><Icon name={copied ? "check" : "quiz"} size={18} />{copied ? "Copied" : "Copy code"}</button><button onClick={() => setEditingPin(true)}><Icon name="quiz" size={18} />Edit code</button></>}</div>
            </div>
            <div className="session-qr-wrap"><SessionQrCode pin={sessionPin} /><span>Scan to join</span></div>
          </Card>
          <StatCard label="Students connected" value={String(participants)} detail={liveState === "waiting" ? "Waiting on Get ready…" : "of 500 capacity"} />
          <StatCard label="Current lap" value={`${lap} / ${totalLaps}`} detail={liveState === "running" ? `${lapSeconds}s until automatic shift` : "Not started"} />
        </div>
        <Card className="live-control-card">
          <div><span className="live-control-icon"><Icon name={liveState === "running" ? "chart" : "quiz"} /></span><span><strong>{liveState === "waiting" ? "Students are ready" : liveState === "running" ? `Lap ${lap} is running` : "Session complete"}</strong><small>{liveState === "waiting" ? "Students remain on the Get ready screen until you start." : liveState === "running" ? "Monitor responses while laps advance automatically." : "The final report is now available."}</small></span></div>
          {liveState === "running" && <><ProgressBar value={((8 - lapSeconds) / 8) * 100} label={`Lap ${lap} progress`} /><p className="automatic-lap-note"><Icon name="refresh" size={16} />The next lap starts automatically.</p></>}
          <div className="live-control-actions">
            {liveState === "waiting" && <Button onClick={() => { setLapSeconds(8); setLiveState("running"); }}>Start quiz</Button>}
            {liveState === "running" && <Button variant="destructive" onClick={() => setLiveState("ended")}>End session</Button>}
            {liveState === "ended" && <Button onClick={() => setView("list")}>Return to sessions</Button>}
          </div>
        </Card>
      </div>
    );
  }

  return (
    <div className="sessions-screen">
      <header className="lecturer-page-heading"><div><span className="screen-kicker">Classroom delivery</span><h1>Sessions</h1><p>Create a room, share its PIN and control when the quiz begins.</p></div><Button onClick={() => setView("setup")}>New session</Button></header>
      <div className="session-overview-grid"><StatCard label="Sessions this month" value="12" detail="+3 from last month" /><StatCard label="Students reached" value="1,847" detail="Across all sessions" /><StatCard label="Average completion" value="94%" detail="Last 30 days" /></div>
      <section className="recent-sessions"><div className="section-title-row"><h2>Recent sessions</h2><span>Last 30 days</span></div>{recentSessions.map((session) => <Card className="session-row-card" key={session.id}><span className="session-row-icon"><Icon name="quiz" /></span><span><strong>{session.title}</strong><small>{session.quiz} · {session.date}</small></span><span><strong>{session.participants}</strong><small>Students</small></span><span className="session-complete"><Icon name="check" size={16} />{session.status}</span></Card>)}</section>
    </div>
  );
}

const topicPerformance = [
  { topic: "Cell structure", accuracy: 88 },
  { topic: "Cell transport", accuracy: 73 },
  { topic: "Genetics", accuracy: 64 },
  { topic: "Cell division", accuracy: 51 },
];

export function ReportsScreen({ quizzes }: { quizzes: LecturerQuiz[] }) {
  const [quizId, setQuizId] = useState(quizzes[0]?.id ?? "all");
  const selectedTitle = useMemo(() => quizzes.find((quiz) => quiz.id === quizId)?.title ?? "All quizzes", [quizzes, quizId]);

  function exportReport() {
    const rows = ["Topic,Accuracy", ...topicPerformance.map((item) => `${item.topic},${item.accuracy}%`)];
    const link = document.createElement("a");
    link.href = URL.createObjectURL(new Blob([rows.join("\n")], { type: "text/csv" }));
    link.download = "class-quiz-report.csv";
    link.click();
    URL.revokeObjectURL(link.href);
  }

  return (
    <div className="reports-screen">
      <header className="lecturer-page-heading"><div><span className="screen-kicker">Learning insights</span><h1>Reports</h1><p>Review participation, accuracy and topics that need attention.</p></div><Button variant="secondary" onClick={exportReport}><Icon name="chart" size={18} />Export CSV</Button></header>
      <div className="report-filter"><label><span>Quiz</span><select value={quizId} onChange={(event) => setQuizId(event.currentTarget.value)}><option value="all">All quizzes</option>{quizzes.map((quiz) => <option value={quiz.id} key={quiz.id}>{quiz.title}</option>)}</select></label><span>Showing results for {selectedTitle}</span></div>
      <div className="report-stat-grid"><StatCard label="Participants" value="487" detail="96% completion" /><StatCard label="Average accuracy" value="72%" detail="+4% from previous session" /><StatCard label="Average response time" value="18.4s" detail="45s question limit" /><StatCard label="Sessions" value="12" detail="Last 30 days" /></div>
      <div className="report-grid">
        <Card className="topic-performance-card"><div className="section-title-row"><h2>Accuracy by topic</h2><span>Correct answers</span></div><div className="topic-bars">{topicPerformance.map((item) => <div key={item.topic}><div><span>{item.topic}</span><strong>{item.accuracy}%</strong></div><ProgressBar value={item.accuracy} /></div>)}</div></Card>
        <Card className="lap-performance-card"><div className="section-title-row"><h2>Lap performance</h2><span>4 laps</span></div><div className="lap-bars">{[78, 74, 69, 63].map((value, index) => <div key={index}><span style={{ height: `${value}%` }} /><strong>Lap {index + 1}</strong><small>{value}%</small></div>)}</div></Card>
      </div>
      <Card className="question-insights-card"><div className="section-title-row"><h2>Question insights</h2><span>Needs review</span></div><div className="insight-list"><div><span className="insight-rank">1</span><span><strong>What is the purpose of mitosis?</strong><small>Cell division · 49% incorrect</small></span><span className="insight-alert"><Icon name="warning" size={16} />Review</span></div><div><span className="insight-rank">2</span><span><strong>Which molecule carries genetic instructions?</strong><small>Genetics · 36% incorrect</small></span><span>64% correct</span></div><div><span className="insight-rank">3</span><span><strong>Where does photosynthesis take place?</strong><small>Photosynthesis · 18% incorrect</small></span><span>82% correct</span></div></div></Card>
    </div>
  );
}
