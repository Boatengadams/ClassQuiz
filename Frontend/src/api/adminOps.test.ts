import { describe, expect, it } from "vitest";
import { ApiError } from "./client";
import { activityQuery, describeActivity, settingErrorMessage } from "./adminOps";

describe("F90: admin operations", () => {
  it("builds the activity query from the filters that are set", () => {
    expect(activityQuery({ action: " student. ", target: "", cursor: null })).toBe(
      "action=student.&limit=50",
    );
    expect(activityQuery({ actorType: "SYSTEM", from: "2026-12-01" })).toBe(
      "actorType=SYSTEM&from=2026-12-01&limit=50",
    );
  });

  it("describes a row in one line", () => {
    expect(
      describeActivity({ actorType: "SYSTEM", action: "quiz_run.auto_end", target: "quiz_run:3" }),
    ).toBe("ClassQuiz · quiz_run.auto_end · quiz_run:3");
    expect(
      describeActivity({
        actorType: "LECTURER",
        actorName: "Dr Mensah",
        action: "lecture_session.open",
      }),
    ).toBe("Dr Mensah · lecture_session.open");
  });

  it("explains a setting outside its range", () => {
    expect(
      settingErrorMessage(
        new ApiError("Choose a value from 10 to 200.", 400, "setting_out_of_range"),
      ),
    ).toBe("Choose a value from 10 to 200.");
  });
});
