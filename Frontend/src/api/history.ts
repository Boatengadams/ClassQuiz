import { endpoints } from "./endpoints";
import { studentRequest } from "./student";
import type { StudentCourse, StudentQuiz } from "./types";

/** The signed-in student's own courses and quizzes (B17). Results and review use play.ts. */
export const listMyCourses = () => studentRequest<StudentCourse[]>(endpoints.myCourses);
export const listMyQuizzes = () => studentRequest<StudentQuiz[]>(endpoints.myQuizzes);

/** "Attended 3 of 5 lectures", or "No lectures yet". */
export function attendanceText(course: Pick<StudentCourse, "lectures" | "attended">): string {
  if (course.lectures === 0) return "No lectures yet";
  return `Attended ${course.attended} of ${course.lectures} lecture${course.lectures === 1 ? "" : "s"}`;
}

/** "3 / 5" and a 0–100 share (0 when nothing was served). */
export function quizScore(quiz: Pick<StudentQuiz, "correct" | "total">) {
  const share = quiz.total > 0 ? Math.round((quiz.correct / quiz.total) * 100) : 0;
  return { text: `${quiz.correct} / ${quiz.total}`, share };
}

/** Where the quiz is: still running, ended, or ended with answers to review. */
export function quizStatus(quiz: Pick<StudentQuiz, "ended" | "answersReleased">): string {
  if (!quiz.ended) return "Still running";
  return quiz.answersReleased ? "Answers ready to review" : "Waiting for answers";
}

/** "AM" from "Ama Mensah"; one letter for one name; "?" for none. */
export function initials(name: string | null | undefined): string {
  const parts = (name ?? "").trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  const first = parts[0][0];
  const last = parts.length > 1 ? parts[parts.length - 1][0] : "";
  return (first + last).toUpperCase();
}
