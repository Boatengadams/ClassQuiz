import type { components } from "./schema";

/** Contract types, generated from ../backend_DB/api/openapi.yaml by `pnpm gen:api`. Never hand-edit schema.d.ts. */
type Schemas = components["schemas"];
export type ApiErrorBody = Partial<Schemas["Error"]>;
export type User = Schemas["User"];
export type Role = Schemas["Role"];
export type AuthResponse = Schemas["AuthResponse"];
export type AuthRequest = Schemas["LoginRequest"];
export type SignupRequest = Schemas["SignupRequest"];
export type ProfileUpdate = Schemas["ProfileUpdate"];
export type Course = Schemas["Course"];
export type CourseInput = Schemas["CourseInput"];
export type RegisterRow = Schemas["RegisterRow"];
export type RegisterRowInput = Schemas["RegisterRowInput"];
export type RegisterRowUpdate = Schemas["RegisterRowUpdate"];
export type RegisterPage = Schemas["RegisterPage"];
export type ImportReport = Schemas["ImportReport"];
export type ImportRow = Schemas["ImportRow"];
export type CheckInRequest = Schemas["CheckInRequest"];
export type CheckInResult = Schemas["CheckInResult"];
export type PlayState = Schemas["PlayState"];
export type PlayEvent = Schemas["PlayEvent"];
export type OptionLetter = Schemas["OptionLetter"];
export type ServedLap = Schemas["ServedLap"];
export type ServedQuestion = Schemas["ServedQuestion"];
export type AnswerItem = Schemas["AnswerItem"];
export type AnswerAck = Schemas["AnswerAck"];
export type StreamTicket = Schemas["StreamTicket"];
/** The quiz run's ranking as the contract sends it (the hand-written `RankingSnapshot` is the old PIN shape). */
export type RunRanking = Schemas["RankingSnapshot"];
export type RunRankRow = Schemas["RankRow"];
export type OwnRank = Schemas["OwnRank"];
export type StudentResult = Schemas["StudentResult"];
export type PlayReviewQuestion = Schemas["ReviewQuestion"];
export type LectureSession = Schemas["LectureSession"];
export type LectureSessionPage = Schemas["LectureSessionPage"];
export type OpenLectureSessionRequest = Schemas["OpenLectureSessionRequest"];
export type LectureLive = Schemas["LectureLive"];
export type RunLive = Schemas["RunLive"];
export type RunState = Schemas["RunState"];
export type AttendanceRecord = Schemas["CheckIn"];
export type FlagReason = Schemas["FlagReason"];
export type QuizSummary = Schemas["QuizSummary"];
export type QuizDetail = Schemas["Quiz"];
export type QuizInput = Schemas["QuizInput"];
export type QuizUpdate = Schemas["QuizUpdate"];
export type QuizStatus = Schemas["QuizStatus"];
export type QuestionInput = Schemas["QuestionInput"];
export type QuizQuestionRecord = Schemas["QuizQuestion"];
export type LapSetting = Schemas["LapSetting"];
export type LapSummary = Schemas["LapSummary"];
export type AiUsage = Schemas["AiUsage"];
export type AiGenerationResult = Schemas["AiGenerationResult"];
export type VenueRecord = Schemas["Venue"];

/*
 * Legacy B1 PIN-quiz types below. They describe the routes the current screens still call and are replaced by
 * generated types as each area's task moves its screens to the contract (F3, F4, …).
 */
export type JoinMode = "nickname" | "index_and_name";
export type SessionStatus = "waiting" | "live" | "ended";
export type QuizQuestion = { id: string; text: string; options: [string, string, string, string]; topic: string; seconds: number; lap: number; correct: "A" | "B" | "C" | "D" | "" };
export type Question = Omit<QuizQuestion, "correct">;
export type Quiz = { id: string; title: string; status: "Draft" | "Ready"; defaultSeconds: number; laps: number; lastEdited?: string; joinMode: JoinMode; questions: QuizQuestion[] };
export type SessionDescriptor = { joinMode: JoinMode; title: string; laps: number; secondsPerQuestion: number; status: SessionStatus };
export type Session = SessionDescriptor & { pin: string };
export type Participant = { id: string; name: string; rank?: number; token?: string };
export type Answer = { questionId: string; option: number | null; elapsedMs?: number };
export type RankingRow = { rank: number; name: string; score: string; time: string; own?: boolean };
export type RankingSnapshot = { studentCount: number; own: { rank: number; correct: number; total: number; time: string; change: number; tied?: boolean }; topTen: RankingRow[]; status?: "provisional" | "final" | "updated" | "waiting"; answersReleased: boolean };
export type ReviewQuestion = { id: string; number: number; topic: string; text: string; options: string[]; answer: string | null; correctAnswer: string; explanation: string; correct: boolean | null };
export type AiReport = { id: string; sessionId: string; content: string };
export type ApiResponse<T> = T;
export type CreateQuizRequest = Omit<Quiz, "id" | "lastEdited">;
export type CreateSessionRequest = { quizId: string; title: string };
export type JoinSessionRequest = { joinMode: JoinMode; nickname?: string; indexAndName?: string };
export type JoinSessionResponse = { participant: Participant; participantToken: string; session: Session };
export type SessionState = { status: SessionStatus; unlocked: boolean; currentLap: number };
export type UnlockRequest = { lap: number };
export type SubmitAnswersRequest = { answers: Answer[] };
export type LiveResults = RankingSnapshot & { participants?: Participant[] };
export type SessionReport = RankingSnapshot & { title: string; completedAt?: string; aggregate: { participants: number; averageAccuracy: number; averageResponseTime: string; sessions: number }; topics: { topic: string; accuracy: number }[]; laps: { lap: number; accuracy: number }[]; questions: { text: string; topic: string; incorrectPercent: number }[] };
export type LinkRequest = Schemas["LinkRequest"];
export type Passkey = Schemas["Passkey"];
export type PasskeyRegistrationOptions = Schemas["PasskeyRegistrationOptions"];
export type PasskeyAuthenticationOptions = Schemas["PasskeyAuthenticationOptions"];
