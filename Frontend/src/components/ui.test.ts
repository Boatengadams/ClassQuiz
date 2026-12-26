import { describe, expect, it } from "vitest";
import {
  buttonClassName,
  celebrates,
  countdownText,
  initials,
  nextFocusInTrap,
  showsPodium,
  toastRole,
  topPercent,
} from "./ui";

describe("buttonClassName", () => {
  it("defaults to primary, md, default state", () => {
    expect(buttonClassName({})).toBe("button button--primary button--md is-default");
  });

  it("maps the older destructive variant to danger", () => {
    expect(buttonClassName({ variant: "destructive" })).toContain("button--danger");
  });

  it("uses the size and extra class", () => {
    expect(buttonClassName({ variant: "ghost", size: "lg", className: "wide" })).toBe(
      "button button--ghost button--lg is-default wide",
    );
  });

  it("loading wins over a forced visual state", () => {
    expect(buttonClassName({ visualState: "pressed", loading: true })).toContain("is-loading");
    expect(buttonClassName({ visualState: "loading" })).toContain("is-loading");
  });
});

describe("nextFocusInTrap", () => {
  const a = { id: "a" } as unknown as HTMLElement;
  const b = { id: "b" } as unknown as HTMLElement;
  const c = { id: "c" } as unknown as HTMLElement;
  const list = [a, b, c];

  it("wraps forward from the last element", () => {
    expect(nextFocusInTrap(list, c, false)).toBe(a);
  });

  it("wraps backward from the first element", () => {
    expect(nextFocusInTrap(list, a, true)).toBe(c);
  });

  it("leaves moves in the middle to the browser", () => {
    expect(nextFocusInTrap(list, b, false)).toBeNull();
    expect(nextFocusInTrap(list, b, true)).toBeNull();
  });

  it("pulls focus back in when it is outside", () => {
    expect(nextFocusInTrap(list, null, false)).toBe(a);
    expect(nextFocusInTrap(list, null, true)).toBe(c);
  });

  it("does nothing with no focusable elements", () => {
    expect(nextFocusInTrap([], null, false)).toBeNull();
  });
});

describe("toastRole", () => {
  it("interrupts only for errors", () => {
    expect(toastRole("error")).toBe("alert");
    expect(toastRole("success")).toBe("status");
    expect(toastRole("info")).toBe("status");
  });
});

describe("F41: lap results helpers", () => {
  it("gives the same initials to a full name and the short form classmates see", () => {
    expect(initials("Kwame Yaw Asante")).toBe("KA");
    expect(initials("Kwame A.")).toBe("KA");
    expect(initials("  ama   mensah ")).toBe("AM");
    expect(initials("Efua")).toBe("E");
    expect(initials("O'Neil-Boateng K.")).toBe("OK");
    expect(initials("")).toBe("?");
    expect(initials(null)).toBe("?");
  });

  it("celebrates only a top-3 rank with at least 60% correct", () => {
    expect(celebrates(3, 6, 10)).toBe(true);
    expect(celebrates(1, 3, 5)).toBe(true); // exactly 60%
    expect(celebrates(4, 10, 10)).toBe(false); // rank 4
    expect(celebrates(1, 5, 9)).toBe(false); // 55.6%
    expect(celebrates(2, 0, 0)).toBe(false); // nothing answered
    expect(celebrates(0, 5, 5)).toBe(false);
  });

  it("shows a podium from 3 rows", () => {
    expect(showsPodium(2)).toBe(false);
    expect(showsPodium(3)).toBe(true);
  });

  it("gives a top percent only with 10 or more students", () => {
    expect(topPercent(1, 9)).toBeNull();
    expect(topPercent(1, 10)).toBe(10);
    expect(topPercent(3, 40)).toBe(8);
    expect(topPercent(1, 500)).toBe(1);
  });

  it("says where the countdown leads", () => {
    expect(countdownText(1, true, 12)).toBe("Lap 2 starts in 12 s");
    expect(countdownText(1, false, 5)).toBe("Back to the waiting room in 5 s");
  });
});

describe("F88: names on the projector", () => {
  it("show first name and surname initial, never the full register name", async () => {
    const { shortName } = await import("./ui");
    expect(shortName("Kwame Asante")).toBe("Kwame A.");
    expect(shortName("  Abena  Kyerewaa Ofori ")).toBe("Abena O.");
    expect(shortName("Esi")).toBe("Esi");
    expect(shortName("")).toBe("");
  });
});

describe("F88: when the room may see results", () => {
  it("only after the quiz ended and its answer grace passed", async () => {
    const { answersClosed } = await import("./ui");
    const end = "2026-12-26T10:00:00Z";
    const at = (s: number) => Date.parse(end) + s * 1000;
    expect(answersClosed("live", null, at(100))).toBe(false);
    expect(answersClosed("ended", end, at(10))).toBe(false);
    expect(answersClosed("ended", end, at(21))).toBe(true);
    expect(answersClosed("ended", null, at(100))).toBe(false);
  });
});
