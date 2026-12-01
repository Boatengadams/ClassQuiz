import { useEffect, useMemo, useState, type FormEvent, type ReactNode } from "react";
import {
  AIBadge,
  Button,
  Card,
  Icon,
  LoadingSkeleton,
  TextInput,
} from "./components/Foundation";
import { LecturerMockData, type LecturerQuestion, type LecturerQuiz } from "./data/lecturerMockData";
import { ReportsScreen, SessionsScreen } from "./LecturerOperations";
import ClassQuizLogo from "./components/ClassQuizLogo";
import GoogleLogo from "./components/GoogleLogo";
import UserProfileDialog from "./components/UserProfileDialog";
import { clearStoredUser, getStoredUser, getUserInitials, storeUser, type AppUser } from "./auth";
import "./lecturer.css";

type LecturerPage = "login" | "quizzes" | "editor" | "sessions" | "reports";
type SaveState = "saved" | "saving" | "unsaved" | "failed";
type LibraryFilter = "All" | "Draft" | "Ready";

type LecturerFlags = {
  loading: boolean;
  empty: boolean;
  libraryError: boolean;
  slowSave: boolean;
  saveFailed: boolean;
};

const initialFlags: LecturerFlags = { loading: false, empty: false, libraryError: false, slowSave: false, saveFailed: false };

function parseLecturerRoute(): { page: LecturerPage; id?: string } {
  const path = window.location.pathname;
  if (path === "/login" || path === "/lecturer/login") return { page: "login" };
  if (path === "/lecturer/sessions") return { page: "sessions" };
  if (path === "/lecturer/reports") return { page: "reports" };
  const match = path.match(/^\/lecturer\/quizzes\/([^/]+)$/);
  if (match) return { page: "editor", id: decodeURIComponent(match[1]) };
  return { page: "quizzes" };
}

function navigate(path: string) {
  window.history.pushState({}, "", path);
  window.dispatchEvent(new PopStateEvent("popstate"));
}

function LecturerNavigation({ page, onNavigate }: { page: LecturerPage; onNavigate: (page: LecturerPage) => void }) {
  const items = [
    { page: "quizzes" as const, label: "Quizzes", icon: "quiz" as const },
    { page: "sessions" as const, label: "Sessions", icon: "play" as const },
    { page: "reports" as const, label: "Reports", icon: "chart" as const },
  ];
  const isActive = (item: LecturerPage) => item === page || (page === "editor" && item === "quizzes");
  return (
    <>
      <nav className="lecturer-mobile-nav" aria-label="Creator navigation">
        <a className="mobile-home-tab" href="/" aria-label="Go to Home"><Icon name="home" size={24} /></a>
        {items.filter((item) => item.page !== "sessions").map((item) => <button className={`mobile-nav-item is-${item.page} ${isActive(item.page) ? "is-active" : ""}`} onClick={() => onNavigate(item.page)} key={item.page}><Icon name={item.icon} /><span>{item.label}</span></button>)}
        <button className={`mobile-session-tab ${isActive("sessions") ? "is-active" : ""}`} onClick={() => onNavigate("sessions")} aria-label="Sessions"><Icon name="play" size={32} /></button>
        <div className="mobile-tab-decoration" aria-hidden="true"><span><Icon name="sparkles" size={21} /></span></div>
      </nav>
      <nav className="lecturer-tablet-rail" aria-label="Creator navigation">
        <span className="lecturer-brand-mark"><ClassQuizLogo /></span>
        {items.map((item) => <button className={isActive(item.page) ? "is-active" : ""} onClick={() => onNavigate(item.page)} key={item.page} aria-label={item.label}><Icon name={item.icon} /></button>)}
      </nav>
      <nav className="lecturer-desktop-sidebar" aria-label="Creator navigation">
        <div className="lecturer-brand"><span className="lecturer-brand-mark"><ClassQuizLogo /></span><span><strong>Class Quiz</strong><small>Creator</small></span></div>
        <div className="lecturer-nav-items">
          {items.map((item) => <button className={isActive(item.page) ? "is-active" : ""} onClick={() => onNavigate(item.page)} key={item.page}><Icon name={item.icon} /><span>{item.label}</span></button>)}
        </div>
      </nav>
    </>
  );
}

export function LecturerAppShell({
  page,
  children,
  user,
  onUserUpdate,
  onNavigate,
  onSignOut,
}: {
  page: LecturerPage;
  children: ReactNode;
  user: AppUser;
  onUserUpdate: (user: AppUser) => void;
  onNavigate: (page: LecturerPage) => void;
  onSignOut: () => void;
}) {
  const [profileOpen, setProfileOpen] = useState(false);
  return (
    <div className="lecturer-shell">
      <LecturerNavigation page={page} onNavigate={onNavigate} />
      <div className="lecturer-main">
        <header className="lecturer-topbar">
          <a href="/" className="creator-home-button" aria-label="Go to Home"><Icon name="home" size={20} /></a>
          <div className="lecturer-profile"><button className="lecturer-profile-button" onClick={() => setProfileOpen(true)} aria-label={`Open ${user.name}'s settings`}><span className="lecturer-avatar">{getUserInitials(user.name)}</span></button></div>
        </header>
        <main className="lecturer-content">{children}</main>
      </div>
      {profileOpen && <UserProfileDialog user={user} onUpdate={(updated) => { storeUser(updated); onUserUpdate(updated); setProfileOpen(false); }} onClose={() => setProfileOpen(false)} onSignOut={onSignOut} />}
    </div>
  );
}

export function LoginScreen({ onSuccess }: { onSuccess: (user: AppUser) => void }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [googleLoading, setGoogleLoading] = useState(false);
  const [error, setError] = useState(false);

  function submit(event: FormEvent) {
    event.preventDefault();
    setLoading(true);
    setError(false);
    window.setTimeout(() => {
      setLoading(false);
      if (email === "lecturer@example.edu" && password === "quiz1234") onSuccess({ name: "Lecturer", email, provider: "email" });
      else setError(true);
    }, 700);
  }

  function continueWithGoogle() {
    setGoogleLoading(true);
    window.setTimeout(() => onSuccess({ name: "Google User", email: "user@gmail.com", provider: "google" }), 700);
  }

  return (
    <main className="lecturer-login">
      <div className="login-panel">
        <a href="/" className="prototype-return">Back to join</a>
        <span className="lecturer-brand-mark login-mark"><ClassQuizLogo /></span>
        <span className="screen-kicker">Your Class Quiz account</span>
        <h1>Sign in to Class Quiz</h1>
        <p>Join classes, revisit results and create quizzes with one account.</p>
        <Button variant="secondary" visualState={googleLoading ? "loading" : "default"} onClick={continueWithGoogle} disabled={googleLoading}><GoogleLogo />{googleLoading ? "Continuing" : "Continue with Google"}</Button>
        <div className="auth-divider"><span>or sign in with email</span></div>
        {error && <div className="login-error" role="alert"><Icon name="warning" /><span><strong>Couldn’t sign in</strong><small>Check your email and password, then try again.</small></span></div>}
        <form onSubmit={submit}>
          <TextInput label="Email" type="email" value={email} onChange={(event) => setEmail(event.currentTarget.value)} autoComplete="email" />
          <label className="password-field">
            <span>Password</span>
            <span><input type={(showPassword ? "text" : "password") as unknown as "password"} value={password} onChange={(event) => setPassword(event.currentTarget.value)} autoComplete="current-password" /><button type="button" onClick={() => setShowPassword((current) => !current)}>{showPassword ? "Hide" : "Show"}</button></span>
          </label>
          <Button type="submit" visualState={loading ? "loading" : "default"} disabled={loading}>{loading ? "Signing in" : "Sign in"}</Button>
        </form>
        <a className="account-link" href="/signup">New here? Create an account</a>
      </div>
    </main>
  );
}

function QuizStatusBadge({ status }: { status: LecturerQuiz["status"] }) {
  return <span className={`quiz-status is-${status.toLowerCase()}`}><span />{status}</span>;
}

function ConfirmDialog({ title, body, onCancel, onConfirm }: { title: string; body: string; onCancel: () => void; onConfirm: () => void }) {
  return (
    <div className="lecturer-overlay" role="presentation" onMouseDown={onCancel}>
      <div className="lecturer-dialog" role="dialog" aria-modal="true" aria-labelledby="confirm-title" onMouseDown={(event) => event.stopPropagation()}>
        <span><Icon name="warning" /></span>
        <h2 id="confirm-title">{title}</h2><p>{body}</p>
        <div><Button variant="secondary" onClick={onCancel}>Cancel</Button><Button variant="destructive" onClick={onConfirm}>Delete</Button></div>
      </div>
    </div>
  );
}

function LibraryEmpty({ noResults, onNew }: { noResults: boolean; onNew: () => void }) {
  return <div className="library-state"><span><Icon name={noResults ? "quiz" : "inbox"} /></span><h2>{noResults ? "No quizzes found" : "Create your first quiz"}</h2><p>{noResults ? "Try a different search or filter." : "Build a reusable quiz for your next class."}</p>{!noResults && <Button onClick={onNew}>New quiz</Button>}</div>;
}

function LibraryError({ onRetry }: { onRetry: () => void }) {
  return <div className="library-state is-error"><span><Icon name="warning" /></span><h2>Couldn’t load quizzes</h2><p>Check your connection and try loading the library again.</p><Button variant="secondary" onClick={onRetry}><Icon name="refresh" size={18} />Retry</Button></div>;
}

export function QuizLibraryScreen({
  quizzes,
  flags,
  onOpen,
  onNew,
  onDuplicate,
  onDelete,
  onRetry,
}: {
  quizzes: LecturerQuiz[];
  flags: LecturerFlags;
  onOpen: (id: string) => void;
  onNew: () => void;
  onDuplicate: (id: string) => void;
  onDelete: (id: string) => void;
  onRetry: () => void;
}) {
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState<LibraryFilter>("All");
  const [deleteId, setDeleteId] = useState<string | null>(null);
  const visible = useMemo(() => (flags.empty ? [] : quizzes).filter((quiz) => quiz.title.toLowerCase().includes(search.toLowerCase()) && (filter === "All" || quiz.status === filter)), [quizzes, search, filter, flags.empty]);
  return (
    <div className="library-screen">
      <header className="lecturer-page-heading"><div><span className="screen-kicker">Quiz management</span><h1>Your quizzes</h1><p>Create, prepare and reuse classroom quizzes.</p></div><Button onClick={onNew}>New quiz</Button></header>
      <div className="library-toolbar">
        <TextInput label="Search quizzes" value={search} onChange={(event) => setSearch(event.currentTarget.value)} placeholder="Search by title" />
        <div className="library-filters" role="group" aria-label="Filter quizzes">{(["All", "Draft", "Ready"] as const).map((item) => <button className={filter === item ? "is-active" : ""} onClick={() => setFilter(item)} key={item}>{item}</button>)}</div>
      </div>
      {flags.loading ? <div className="library-loading">{[1, 2, 3].map((item) => <LoadingSkeleton key={item} />)}</div>
        : flags.libraryError ? <LibraryError onRetry={onRetry} />
        : visible.length === 0 ? <LibraryEmpty noResults={!flags.empty && (Boolean(search) || filter !== "All")} onNew={onNew} />
        : (
          <>
            <div className="quiz-table">
              <div className="quiz-table-head"><span>Quiz</span><span>Questions</span><span>Laps</span><span>Status</span><span>Last edited</span><span>Actions</span></div>
              {visible.map((quiz) => <div className="quiz-table-row" key={quiz.id}><button className="quiz-title-button" onClick={() => onOpen(quiz.id)}>{quiz.title}</button><span>{quiz.questions.length}</span><span>{quiz.laps}</span><QuizStatusBadge status={quiz.status} /><span>{quiz.lastEdited}</span><div className="row-actions"><button onClick={() => onOpen(quiz.id)}>Open</button><button onClick={() => onDuplicate(quiz.id)}>Duplicate</button><button className="delete-action" onClick={() => setDeleteId(quiz.id)}>Delete</button></div></div>)}
            </div>
            <div className="quiz-card-list">
              {visible.map((quiz) => <Card className="quiz-library-card" key={quiz.id}><div className="quiz-card-heading"><span className="quiz-library-icon"><Icon name="quiz" /></span><span><h2>{quiz.title}</h2><p>{quiz.questions.length} questions · {quiz.laps} laps</p><small>Edited {quiz.lastEdited}</small></span><QuizStatusBadge status={quiz.status} /></div><div className="quiz-card-actions"><Button variant="secondary" onClick={() => onOpen(quiz.id)}>Open</Button><button onClick={() => onDuplicate(quiz.id)}>Duplicate</button><button className="delete-action" onClick={() => setDeleteId(quiz.id)}>Delete</button></div></Card>)}
            </div>
          </>
        )}
      {deleteId && <ConfirmDialog title="Delete this quiz?" body="This removes the quiz and its questions from your library." onCancel={() => setDeleteId(null)} onConfirm={() => { onDelete(deleteId); setDeleteId(null); }} />}
    </div>
  );
}

function SaveIndicator({ state, onRetry }: { state: SaveState; onRetry: () => void }) {
  const content = {
    saved: { icon: "check" as const, text: "Saved" },
    saving: { icon: "refresh" as const, text: "Saving" },
    unsaved: { icon: "info" as const, text: "Unsaved changes" },
    failed: { icon: "warning" as const, text: "Save failed" },
  }[state];
  return <div className={`save-indicator is-${state}`}><Icon name={content.icon} size={16} /><span>{content.text}</span>{state === "failed" && <button onClick={onRetry}>Retry</button>}</div>;
}

function emptyQuestion(lap = 1, seconds = 45): LecturerQuestion {
  return { id: `question-${Date.now()}`, text: "", options: ["", "", "", ""], correct: "", topic: "", seconds, lap };
}

function AIQuestionGeneratorDialog({
  laps,
  defaultSeconds,
  maxQuestions,
  initialReferenceFiles,
  onCancel,
  onGenerate,
}: {
  laps: number;
  defaultSeconds: number;
  maxQuestions: number;
  initialReferenceFiles: File[];
  onCancel: () => void;
  onGenerate: (questions: LecturerQuestion[]) => void;
}) {
  const [topic, setTopic] = useState("");
  const [notes, setNotes] = useState("");
  const [count, setCount] = useState(Math.min(4, maxQuestions));
  const [difficulty, setDifficulty] = useState("Mixed");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [generated, setGenerated] = useState<LecturerQuestion[]>([]);
  const [referenceFiles, setReferenceFiles] = useState<File[]>(initialReferenceFiles);
  const [fileError, setFileError] = useState("");

  function addReferenceFiles(files: FileList | null) {
    if (!files) return;
    const allowedExtensions = [".png", ".jpg", ".jpeg", ".webp", ".pdf", ".ppt", ".pptx"];
    const incoming = Array.from(files);
    const invalid = incoming.find((file) => !allowedExtensions.some((extension) => file.name.toLowerCase().endsWith(extension)));
    if (invalid) {
      setFileError("Use slide images, PDF, PPT or PPTX files.");
      return;
    }
    const oversized = incoming.find((file) => file.size > 20 * 1024 * 1024);
    if (oversized) {
      setFileError("Each reference file must be 20 MB or smaller.");
      return;
    }
    setReferenceFiles((current) => [...current, ...incoming].slice(0, 6));
    setFileError("");
  }

  function generate() {
    if (!topic.trim() && referenceFiles.length === 0) {
      setError("Enter a topic or add reference material.");
      return;
    }
    setLoading(true);
    window.setTimeout(() => {
      const sourceTopic = topic.trim() || "Uploaded material";
      const draft = Array.from({ length: count }, (_, index): LecturerQuestion => ({
        id: `ai-question-${Date.now()}-${index}`,
        text: referenceFiles.length > 0
          ? `${sourceTopic}: ${difficulty.toLowerCase()} question ${index + 1} based on ${referenceFiles[index % referenceFiles.length].name}`
          : `${sourceTopic}: ${difficulty.toLowerCase()} practice question ${index + 1}`,
        options: [
          `Best supported answer for ${sourceTopic}`,
          `Plausible alternative ${index + 1}`,
          `Related but incomplete response`,
          `Common misconception`,
        ],
        correct: "A",
        topic: sourceTopic,
        seconds: defaultSeconds,
        lap: (index % laps) + 1,
      }));
      setLoading(false);
      setGenerated(draft);
    }, 1100);
  }

  return (
    <div className="lecturer-overlay" role="presentation" onMouseDown={onCancel}>
      <div className="ai-generator-dialog" role="dialog" aria-modal="true" aria-labelledby="ai-generator-title" onMouseDown={(event) => event.stopPropagation()}>
        <div className="ai-generator-heading"><AIBadge /><h2 id="ai-generator-title">Generate quiz questions</h2><p>Create an editable draft distributed across your quiz laps.</p></div>
        <label className={error ? "has-error" : ""}><span>Topic</span><input value={topic} onChange={(event) => { setTopic(event.currentTarget.value); setError(""); }} placeholder="For example, Cell biology" />{error && <small><Icon name="warning" size={15} />{error}</small>}</label>
        <label><span>Notes or learning goals</span><textarea value={notes} onChange={(event) => setNotes(event.currentTarget.value)} rows={4} placeholder="Paste notes or describe what students should learn" /></label>
        <div className="ai-reference-upload">
          <div><strong>Reference material</strong><span>Optional · Up to 6 files, 20 MB each</span></div>
          <label>
            <input type="file" multiple accept="image/png,image/jpeg,image/webp,.pdf,.ppt,.pptx,application/pdf,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation" onChange={(event) => { addReferenceFiles(event.currentTarget.files); event.currentTarget.value = ""; }} />
            <span className="ai-upload-icon"><Icon name="quiz" /></span>
            <span><strong>Add slides or documents</strong><small>Images, PDF, PPT or PPTX</small></span>
          </label>
          {fileError && <p className="ai-file-error"><Icon name="warning" size={16} />{fileError}</p>}
          {referenceFiles.length > 0 && <div className="ai-reference-list">{referenceFiles.map((file) => <div key={`${file.name}-${file.lastModified}`}><span className="ai-file-icon"><Icon name="quiz" size={18} /></span><span><strong>{file.name}</strong><small>{(file.size / 1024 / 1024).toFixed(1)} MB</small></span><button aria-label={`Remove ${file.name}`} onClick={() => setReferenceFiles((current) => current.filter((item) => item !== file))}><Icon name="close" size={18} /></button></div>)}</div>}
        </div>
        <div className="ai-generator-grid">
          <label><span>Number of questions</span><select value={count} onChange={(event) => setCount(Number(event.currentTarget.value))}>{[4, 8, 12, 16, 20].filter((value) => value <= maxQuestions).map((value) => <option value={value} key={value}>{value} questions</option>)}{maxQuestions > 0 && ![4, 8, 12, 16, 20].includes(maxQuestions) && <option value={maxQuestions}>{maxQuestions} questions</option>}</select></label>
          <label><span>Difficulty</span><select value={difficulty} onChange={(event) => setDifficulty(event.currentTarget.value)}><option>Mixed</option><option>Foundational</option><option>Intermediate</option><option>Advanced</option></select></label>
        </div>
        <div className="ai-generator-summary"><Icon name="info" size={16} /><span>{laps} laps · {defaultSeconds} seconds each · {referenceFiles.length > 0 ? `${referenceFiles.length} reference file${referenceFiles.length === 1 ? "" : "s"} attached` : "No reference files"} · All questions remain editable</span></div>
        {generated.length > 0 && <div className="ai-draft-preview"><div><strong>Draft preview</strong><span>{generated.length} questions</span></div>{generated.map((question, index) => <div className="ai-preview-row" key={question.id}><span>{index + 1}</span><span><strong>{question.text}</strong><small>Lap {question.lap} · Correct answer A</small></span><button aria-label={`Remove question ${index + 1}`} onClick={() => setGenerated((current) => current.filter((item) => item.id !== question.id))}><Icon name="close" size={18} /></button></div>)}</div>}
        <div className="ai-generator-actions"><Button variant="secondary" onClick={onCancel}>Cancel</Button>{generated.length > 0 ? <Button onClick={() => onGenerate(generated)}><Icon name="check" size={18} />Add {generated.length} questions</Button> : <Button onClick={generate} visualState={loading ? "loading" : "default"} disabled={loading}><Icon name="sparkles" size={18} />{loading ? "Generating draft" : "Generate draft"}</Button>}</div>
        <small className="ai-mock-caption">Review generated content for accuracy before adding it to your quiz.</small>
      </div>
    </div>
  );
}

function QuestionListItem({ question, index, active, canUp, canDown, onEdit, onMove, onDuplicate, onDelete }: { question: LecturerQuestion; index: number; active: boolean; canUp: boolean; canDown: boolean; onEdit: () => void; onMove: (direction: -1 | 1) => void; onDuplicate: () => void; onDelete: () => void }) {
  return <div className={`question-list-item ${active ? "is-active" : ""}`}><button className="question-list-main" onClick={onEdit}><span>{index + 1}</span><span><strong>{question.text || "Untitled question"}</strong><small>{question.topic || "No topic"} · Correct: {question.correct || "Not set"}</small></span><Icon name="arrowRight" size={18} /></button><div className="question-item-actions"><button disabled={!canUp} onClick={() => onMove(-1)}>Move up</button><button disabled={!canDown} onClick={() => onMove(1)}>Move down</button><button onClick={onDuplicate}>Duplicate</button><button className="delete-action" onClick={onDelete}>Delete</button></div></div>;
}

function QuestionForm({ question, laps, defaultSeconds, onChange, onSave, onCancel, errors }: { question: LecturerQuestion; laps: number; defaultSeconds: number; onChange: (question: LecturerQuestion) => void; onSave: () => void; onCancel: () => void; errors: Record<string, string> }) {
  const updateOption = (index: number, value: string) => { const options = [...question.options] as LecturerQuestion["options"]; options[index] = value; onChange({ ...question, options }); };
  return (
    <div className="question-form">
      <div className="question-form-heading"><div><span className="screen-kicker">Question editor</span><h2>{question.text ? "Edit question" : "New question"}</h2></div></div>
      <label className={errors.text ? "has-error" : ""}><span>Question text</span><textarea value={question.text} onChange={(event) => onChange({ ...question, text: event.currentTarget.value })} rows={4} />{errors.text && <small><Icon name="warning" size={15} />{errors.text}</small>}</label>
      <fieldset><legend>Answer options</legend>{question.options.map((option, index) => <label className={errors[`option${index}`] ? "has-error option-field" : "option-field"} key={index}><span>{(["A", "B", "C", "D"] as const)[index]}</span><input value={option} onChange={(event) => updateOption(index, event.currentTarget.value)} />{errors[`option${index}`] && <small><Icon name="warning" size={15} />{errors[`option${index}`]}</small>}</label>)}</fieldset>
      <div className="question-form-grid">
        <label className={errors.correct ? "has-error" : ""}><span>Correct answer</span><select value={question.correct} onChange={(event) => onChange({ ...question, correct: event.currentTarget.value as LecturerQuestion["correct"] })}><option value="">Choose</option>{["A", "B", "C", "D"].map((letter) => <option key={letter}>{letter}</option>)}</select>{errors.correct && <small><Icon name="warning" size={15} />{errors.correct}</small>}</label>
        <label className={errors.topic ? "has-error" : ""}><span>Topic</span><input list="topic-options" value={question.topic} onChange={(event) => onChange({ ...question, topic: event.currentTarget.value })} placeholder="Select or type" /><datalist id="topic-options"><option value="Cell structure" /><option value="Genetics" /><option value="Cell division" /></datalist>{errors.topic && <small><Icon name="warning" size={15} />{errors.topic}</small>}</label>
        <label><span>Seconds</span><select value={question.seconds || defaultSeconds} onChange={(event) => onChange({ ...question, seconds: Number(event.currentTarget.value) })}>{[10, 15, 20, 30, 45, 60].map((value) => <option key={value} value={value}>{value} seconds</option>)}</select></label>
        <label><span>Lap</span><select value={question.lap} onChange={(event) => onChange({ ...question, lap: Number(event.currentTarget.value) })}>{Array.from({ length: laps }, (_, index) => <option key={index + 1} value={index + 1}>Lap {index + 1}</option>)}</select></label>
      </div>
      <div className="question-form-actions"><Button variant="secondary" onClick={onCancel}>Cancel</Button><Button onClick={onSave}>Save question</Button></div>
    </div>
  );
}

export function QuizEditorScreen({ quiz, flags, onUpdate, onBack }: { quiz: LecturerQuiz; flags: LecturerFlags; onUpdate: (quiz: LecturerQuiz) => void; onBack: () => void }) {
  const [selectedId, setSelectedId] = useState<string | null>(quiz.questions[0]?.id ?? null);
  const [draft, setDraft] = useState<LecturerQuestion | null>(quiz.questions[0] ? { ...quiz.questions[0], options: [...quiz.questions[0].options] as LecturerQuestion["options"] } : null);
  const [formOpen, setFormOpen] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [saveState, setSaveState] = useState<SaveState>("saved");
  const [deleteId, setDeleteId] = useState<string | null>(null);
  const [aiGeneratorOpen, setAiGeneratorOpen] = useState(false);
  const [generatorFiles, setGeneratorFiles] = useState<File[]>([]);

  function queueSave(nextQuiz: LecturerQuiz) {
    onUpdate(nextQuiz);
    setSaveState("unsaved");
    window.setTimeout(() => {
      setSaveState("saving");
      window.setTimeout(() => setSaveState(flags.saveFailed ? "failed" : "saved"), flags.slowSave ? 1800 : 650);
    }, 350);
  }

  function validate(question: LecturerQuestion) {
    const next: Record<string, string> = {};
    if (!question.text.trim()) next.text = "Question text is required.";
    question.options.forEach((option, index) => { if (!option.trim()) next[`option${index}`] = `Option ${["A", "B", "C", "D"][index]} is required.`; });
    if (!question.correct) next.correct = "Choose the correct answer.";
    if (!question.topic.trim()) next.topic = "Topic is required.";
    setErrors(next);
    return Object.keys(next).length === 0;
  }

  function saveQuestion() {
    if (!draft || !validate(draft)) return;
    const exists = quiz.questions.some((question) => question.id === draft.id);
    if (!exists && quiz.questions.length >= 20) return;
    queueSave({ ...quiz, questions: exists ? quiz.questions.map((question) => question.id === draft.id ? draft : question) : [...quiz.questions, draft], lastEdited: "Just now" });
    setSelectedId(draft.id);
    setFormOpen(false);
  }

  function editQuestion(question: LecturerQuestion) {
    setSelectedId(question.id); setDraft({ ...question, options: [...question.options] as LecturerQuestion["options"] }); setErrors({}); setFormOpen(true);
  }

  function moveQuestion(id: string, direction: -1 | 1) {
    const index = quiz.questions.findIndex((question) => question.id === id);
    const target = index + direction;
    if (target < 0 || target >= quiz.questions.length || quiz.questions[target].lap !== quiz.questions[index].lap) return;
    const questions = [...quiz.questions]; [questions[index], questions[target]] = [questions[target], questions[index]]; queueSave({ ...quiz, questions });
  }

  function duplicateQuestion(id: string) {
    if (quiz.questions.length >= 20) return;
    const source = quiz.questions.find((question) => question.id === id); if (!source) return;
    const copy = { ...source, id: `question-${Date.now()}`, text: `${source.text} (copy)`, options: [...source.options] as LecturerQuestion["options"] };
    const index = quiz.questions.findIndex((question) => question.id === id);
    const questions = [...quiz.questions]; questions.splice(index + 1, 0, copy); queueSave({ ...quiz, questions });
  }

  function addGeneratorFiles(files: FileList | null) {
    if (!files) return;
    const allowedExtensions = [".png", ".jpg", ".jpeg", ".webp", ".pdf", ".ppt", ".pptx"];
    const accepted = Array.from(files).filter((file) =>
      file.size <= 20 * 1024 * 1024 &&
      allowedExtensions.some((extension) => file.name.toLowerCase().endsWith(extension)),
    );
    setGeneratorFiles((current) => [...current, ...accepted].slice(0, 6));
  }

  const validQuiz = Boolean(quiz.title.trim()) && quiz.questions.length > 0 && quiz.questions.every((question) => question.text.trim() && question.options.every((option) => option.trim()) && question.correct && question.topic.trim());
  const reasons = [!quiz.title.trim() ? "Add a quiz title." : "", quiz.questions.length === 0 ? "Add at least one question." : "", quiz.questions.some((question) => !question.text.trim() || question.options.some((option) => !option.trim()) || !question.correct || !question.topic.trim()) ? "Complete every required question field." : ""].filter(Boolean);
  const grouped = Array.from({ length: quiz.laps }, (_, index) => ({ lap: index + 1, questions: quiz.questions.filter((question) => question.lap === index + 1) }));

  return (
    <div className={`editor-screen ${formOpen ? "is-form-open" : ""}`}>
      <header className="editor-header"><button className="back-to-library" onClick={onBack}><Icon name="arrowRight" size={18} />Quizzes</button><div><span className="screen-kicker">Quiz editor</span><h1>{quiz.title || "Untitled quiz"}</h1></div><SaveIndicator state={saveState} onRetry={() => { setSaveState("saving"); window.setTimeout(() => setSaveState(flags.saveFailed ? "failed" : "saved"), flags.slowSave ? 1800 : 650); }} /></header>
      <Card className="quiz-settings">
        <h2>Quiz settings</h2>
        <div><label><span>Title</span><input value={quiz.title} onChange={(event) => queueSave({ ...quiz, title: event.currentTarget.value })} /></label><label><span>Default seconds</span><select value={quiz.defaultSeconds} onChange={(event) => queueSave({ ...quiz, defaultSeconds: Number(event.currentTarget.value) })}>{[10, 15, 20, 30, 45, 60].map((value) => <option key={value}>{value}</option>)}</select></label><label><span>Number of laps</span><select value={quiz.laps} onChange={(event) => queueSave({ ...quiz, laps: Number(event.currentTarget.value) })}>{[1, 2, 3, 4].map((value) => <option key={value}>{value}</option>)}</select></label></div>
      </Card>
      <div className="editor-summary"><span>{quiz.questions.length} questions · {quiz.laps} laps · {quiz.questions.length ? Math.ceil(quiz.questions.length / quiz.laps) : 0} per lap · Username only</span><QuizStatusBadge status={quiz.status} /><Button variant="secondary" disabled={!validQuiz || quiz.status === "Ready"} onClick={() => queueSave({ ...quiz, status: "Ready" })}>Mark as ready</Button></div>
      {!validQuiz && <div className="ready-reasons"><strong>Before marking ready:</strong><ul>{reasons.map((reason) => <li key={reason}><Icon name="warning" size={15} />{reason}</li>)}</ul></div>}
      <div className="editor-layout">
        <section className="question-list-panel">
          <div className="panel-heading"><div><h2>Questions</h2><label className="question-source-upload"><input type="file" multiple accept="image/png,image/jpeg,image/webp,.pdf,.ppt,.pptx,application/pdf,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation" onChange={(event) => { addGeneratorFiles(event.currentTarget.files); event.currentTarget.value = ""; }} /><Icon name="quiz" size={17} /><span>{generatorFiles.length ? `${generatorFiles.length} file${generatorFiles.length === 1 ? "" : "s"} uploaded` : "Upload files"}</span></label></div><div className="panel-heading-actions"><button className={`ai-generate-button ${generatorFiles.length ? "has-files" : ""}`} disabled={quiz.questions.length >= 20} onClick={() => setAiGeneratorOpen(true)}><Icon name="sparkles" size={18} />{generatorFiles.length ? "Generate" : "Generate with AI"}{generatorFiles.length > 0 && <span className="generate-ready-orb" aria-label="Files ready to generate" />}</button><Button disabled={quiz.questions.length >= 20} onClick={() => { const question = emptyQuestion(1, quiz.defaultSeconds); setDraft(question); setSelectedId(question.id); setErrors({}); setFormOpen(true); }}>Add question</Button></div></div>
          {grouped.map((group) => <div className="lap-group" key={group.lap}><h3>Lap {group.lap}<span>{group.questions.length}</span></h3>{group.questions.length === 0 ? <p className="empty-lap">No questions in this lap.</p> : group.questions.map((question, index) => <QuestionListItem key={question.id} question={question} index={quiz.questions.indexOf(question)} active={selectedId === question.id} canUp={index > 0} canDown={index < group.questions.length - 1} onEdit={() => editQuestion(question)} onMove={(direction) => moveQuestion(question.id, direction)} onDuplicate={() => duplicateQuestion(question.id)} onDelete={() => setDeleteId(question.id)} />)}</div>)}
        </section>
        <section className="question-form-panel">
          {draft ? <QuestionForm question={draft} laps={quiz.laps} defaultSeconds={quiz.defaultSeconds} onChange={(question) => { setDraft(question); setSaveState("unsaved"); }} onSave={saveQuestion} onCancel={() => setFormOpen(false)} errors={errors} /> : <div className="select-question-state"><Icon name="quiz" /><h2>Select a question</h2><p>Choose a question to edit or add a new one.</p></div>}
        </section>
      </div>
      {aiGeneratorOpen && <AIQuestionGeneratorDialog laps={quiz.laps} defaultSeconds={quiz.defaultSeconds} maxQuestions={20 - quiz.questions.length} initialReferenceFiles={generatorFiles} onCancel={() => setAiGeneratorOpen(false)} onGenerate={(questions) => { queueSave({ ...quiz, questions: [...quiz.questions, ...questions].slice(0, 20), lastEdited: "Just now" }); setAiGeneratorOpen(false); }} />}
      {deleteId && <ConfirmDialog title="Delete this question?" body="This removes the question from the quiz." onCancel={() => setDeleteId(null)} onConfirm={() => { queueSave({ ...quiz, questions: quiz.questions.filter((question) => question.id !== deleteId) }); if (selectedId === deleteId) { setSelectedId(null); setDraft(null); } setDeleteId(null); }} />}
    </div>
  );
}

export default function LecturerPrototype() {
  const initialRoute = parseLecturerRoute();
  const initialUser = getStoredUser();
  const [route, setRoute] = useState(initialRoute);
  const [user, setUser] = useState<AppUser | null>(initialUser);
  const [quizzes, setQuizzes] = useState<LecturerQuiz[]>(new URLSearchParams(window.location.search).get("new") === "1" ? [] : LecturerMockData);
  const [flags, setFlags] = useState(initialFlags);

  useEffect(() => {
    const onPopState = () => setRoute(parseLecturerRoute());
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, []);

  function go(page: LecturerPage, id?: string) {
    const path = page === "login" ? "/login" : page === "quizzes" ? "/lecturer/quizzes" : page === "editor" ? `/lecturer/quizzes/${id}` : `/lecturer/${page}`;
    navigate(path);
  }

  function createQuiz() {
    const quiz: LecturerQuiz = { id: `quiz-${Date.now()}`, title: "Untitled quiz", status: "Draft", defaultSeconds: 45, laps: 4, lastEdited: "Just now", questions: [], joinMode: "nickname" };
    setQuizzes((current) => [quiz, ...current]); go("editor", quiz.id);
  }

  if (!user || route.page === "login") return <LoginScreen onSuccess={(signedInUser) => { storeUser(signedInUser); setUser(signedInUser); window.location.href = "/"; }} />;
  const activeQuiz = route.id ? quizzes.find((quiz) => quiz.id === route.id) : undefined;
  let content: ReactNode;
  if (route.page === "sessions") content = <SessionsScreen quizzes={quizzes} />;
  else if (route.page === "reports") content = <ReportsScreen quizzes={quizzes} />;
  else if (route.page === "editor" && activeQuiz) content = <QuizEditorScreen quiz={activeQuiz} flags={flags} onUpdate={(updated) => setQuizzes((current) => current.map((quiz) => quiz.id === updated.id ? updated : quiz))} onBack={() => go("quizzes")} />;
  else content = <QuizLibraryScreen quizzes={quizzes} flags={flags} onOpen={(id) => go("editor", id)} onNew={createQuiz} onDuplicate={(id) => { const source = quizzes.find((quiz) => quiz.id === id); if (source) setQuizzes((current) => [{ ...source, id: `quiz-${Date.now()}`, title: `${source.title} (copy)`, status: "Draft", lastEdited: "Just now", questions: source.questions.map((question) => ({ ...question, id: `${question.id}-${Date.now()}` })) }, ...current]); }} onDelete={(id) => setQuizzes((current) => current.filter((quiz) => quiz.id !== id))} onRetry={() => setFlags((current) => ({ ...current, libraryError: false }))} />;

  return <LecturerAppShell page={route.page} user={user} onUserUpdate={setUser} onNavigate={(page) => go(page)} onSignOut={() => { clearStoredUser(); setUser(null); go("login"); }}>{content}</LecturerAppShell>;
}
