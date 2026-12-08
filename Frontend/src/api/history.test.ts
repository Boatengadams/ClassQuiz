import { afterEach, describe, expect, it, vi } from "vitest";
import { attendanceText, initials, listMyCourses, listMyQuizzes, quizScore, quizStatus } from "./history";
import { initials as sharedInitials } from "../components/ui";

afterEach(() => vi.unstubAllGlobals());

describe("the student's history", () => {
  it("asks for the student's own courses and quizzes", async () => {
    const urls: string[] = [];
    vi.stubGlobal("fetch", async (url: string) => {
      urls.push(url);
      return new Response("[]", { status: 200, headers: { "Content-Type": "application/json" } });
    });
    await listMyCourses();
    await listMyQuizzes();
    expect(urls[0]).toMatch(/\/students\/me\/courses$/);
    expect(urls[1]).toMatch(/\/students\/me\/quizzes$/);
  });

  it("puts attendance, scores and status in words", () => {
    expect(attendanceText({ lectures: 0, attended: 0 })).toBe("No lectures yet");
    expect(attendanceText({ lectures: 1, attended: 1 })).toBe("Attended 1 of 1 lecture");
    expect(attendanceText({ lectures: 5, attended: 3 })).toBe("Attended 3 of 5 lectures");
    expect(quizScore({ correct: 3, total: 4 })).toEqual({ text: "3 / 4", share: 75 });
    expect(quizScore({ correct: 0, total: 0 }).share).toBe(0);
    expect(quizStatus({ ended: false, answersReleased: false })).toBe("Still running");
    expect(quizStatus({ ended: true, answersReleased: false })).toBe("Waiting for answers");
    expect(quizStatus({ ended: true, answersReleased: true })).toBe("Answers ready to review");
  });

  it("makes initials", () => {
    expect(initials("Ama Mensah")).toBe("AM");
    expect(initials("  kofi  ")).toBe("K");
    expect(initials("Esi Ama Owusu")).toBe("EO");
    expect(initials("")).toBe("?");
    // the same helper as the results screens (F43), so a student's avatar never changes between screens
    expect(initials).toBe(sharedInitials);
    expect(initials("Kwame A.")).toBe(initials("Kwame Yaw Asante"));
  });
});
