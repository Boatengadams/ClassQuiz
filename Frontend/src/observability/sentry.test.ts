import { describe, expect, it } from "vitest";
import { initSentry, scrubEvent } from "./sentry";

describe("Sentry event scrubbing", () => {
  it("removes identifying request data and limits breadcrumb details", () => {
    const event = {
      user: { id: "student-1", email: "student@example.test" },
      request: {
        url: "https://classquiz.test/api/runs/123456/events?code=123456&ticket=abc",
        cookies: "session=secret",
        headers: { Authorization: "Bearer secret" },
        data: { indexNumber: "12345678" },
      },
      extra: { answer: "A" },
      breadcrumbs: [
        { category: "fetch", data: { url: "https://classquiz.test/api/runs/123?ticket=abc" } },
        { category: "console", message: "student data" },
        { category: "ui.click", message: "clicked student record", data: { target: "submit" } },
      ],
    } as unknown as Parameters<typeof scrubEvent>[0];

    const scrubbed = scrubEvent(event);
    expect(scrubbed.user).toBeUndefined();
    expect(scrubbed.request).toEqual({ url: "https://classquiz.test/api/runs/{id}/events" });
    expect(scrubbed.extra).toBeUndefined();
    expect(scrubbed.breadcrumbs).toEqual([
      { category: "fetch", data: { url: "https://classquiz.test/api/runs/123" } },
      { category: "ui.click", data: { target: "submit" } },
    ]);
  });

  it("does not initialize when the DSN is empty", () => {
    expect(initSentry("")).toBe(false);
  });
});
