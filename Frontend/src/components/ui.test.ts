import { describe, expect, it } from "vitest";
import { buttonClassName, nextFocusInTrap, toastRole } from "./ui";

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
