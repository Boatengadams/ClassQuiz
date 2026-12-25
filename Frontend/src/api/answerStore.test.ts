import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./client";
import { STUDENT_CHANGED, studentTokens } from "./student";
import { indexedDbStore, memoryOnlyStore, type AnswerStore, type Owner } from "./answerStore";
import { AnswerQueue, flushAnswers } from "./play";
import type { AnswerAck, AnswerItem } from "./types";

type Row = { studentId: string; runId: string; item: AnswerItem };

/** A store kept in a Map, standing in for IndexedDB (Vitest runs in Node, which has none). */
function mapStore(): AnswerStore & { rows: Map<string, Row> } {
  const rows = new Map<string, Row>();
  const key = (o: Owner, q: string) => `${o.studentId}:${o.runId}:${q}`;
  return {
    rows,
    persistent: true,
    put: async (o, item) => {
      if (!rows.has(key(o, item.questionId))) rows.set(key(o, item.questionId), { ...o, item });
    },
    remove: async (o, ids) => {
      for (const id of ids) rows.delete(key(o, id));
    },
    load: async (o) =>
      [...rows.values()]
        .filter((r) => r.studentId === o.studentId && r.runId === o.runId)
        .map((r) => r.item),
    keepOnly: async (studentId) => {
      for (const [k, r] of [...rows]) if (r.studentId !== studentId) rows.delete(k);
    },
    clearRun: async (o) => {
      for (const [k, r] of [...rows]) {
        if (r.studentId === o.studentId && r.runId === o.runId) rows.delete(k);
      }
    },
    clearAll: async () => rows.clear(),
  };
}

const ama: Owner = { studentId: "s1", runId: "r1" };
const kofi: Owner = { studentId: "s2", runId: "r1" };

const ack = (acknowledged: string[]): AnswerAck => ({
  acknowledged,
  results: undefined,
  ranking: {
    status: "provisional",
    studentCount: 1,
    own: null,
    topTen: [],
    answersReleased: false,
  },
});

describe("F82: unsent answers kept on the device", () => {
  it("keeps each queued answer until the server acknowledges it", async () => {
    const store = mapStore();
    const queue = new AnswerQueue(store, ama);
    queue.add({ questionId: "q1", option: "A", elapsedMs: 900 });
    queue.add({ questionId: "q2", option: null, elapsedMs: 30000 });
    expect(store.rows.size).toBe(2);
    await flushAnswers("r1", queue, async () => ack(["q1"]));
    expect([...store.rows.keys()]).toEqual(["s1:r1:q2"]);
  });

  it("a reload puts the unsent answers back first, and never twice", async () => {
    const store = mapStore();
    const before = new AnswerQueue(store, ama);
    before.add({ questionId: "q1", option: "B" });
    before.add({ questionId: "q2", option: "C" });

    const after = new AnswerQueue(store, ama);
    after.add({ questionId: "q3", option: "D" });
    expect(await after.restore()).toEqual(["q1", "q2"]);
    expect(after.ids()).toEqual(["q1", "q2", "q3"]);
    expect(await after.restore()).toEqual([]);
    expect(after.size).toBe(3);
  });

  it("keeps the first choice when a question is answered again after a reload", async () => {
    const store = mapStore();
    new AnswerQueue(store, ama).add({ questionId: "q1", option: "A" });
    const after = new AnswerQueue(store, ama);
    await after.restore();
    after.add({ questionId: "q1", option: "B" });
    expect(after.pending()).toEqual([{ questionId: "q1", option: "A" }]);
  });

  it("on a shared phone, another student never gets someone else's answers, and they are deleted", async () => {
    const store = mapStore();
    new AnswerQueue(store, ama).add({ questionId: "q1", option: "A" });
    // Ama's session ended without signing out; Kofi joins the same quiz on this phone
    const kofiQueue = new AnswerQueue(store, kofi);
    expect(await kofiQueue.restore()).toEqual([]);
    expect(kofiQueue.size).toBe(0);
    expect(await store.load(ama)).toEqual([]);
  });

  it("keeps runs apart and clears them", async () => {
    const store = mapStore();
    new AnswerQueue(store, ama).add({ questionId: "q1", option: "A" });
    new AnswerQueue(store, { studentId: "s1", runId: "r2" }).add({ questionId: "q1", option: "B" });
    await store.clearRun(ama);
    expect(await store.load(ama)).toEqual([]);
    expect(await store.load({ studentId: "s1", runId: "r2" })).toHaveLength(1);
    await store.clearAll();
    expect(store.rows.size).toBe(0);
  });

  it("without a signed-in student nothing is kept", async () => {
    const store = mapStore();
    const queue = new AnswerQueue(store, { studentId: "", runId: "r1" });
    queue.add({ questionId: "q1", option: "A" });
    expect(store.rows.size).toBe(0);
    expect(queue.persistent).toBe(false);
  });

  it("without IndexedDB nothing is kept and the queue says so", async () => {
    const store = indexedDbStore(undefined);
    expect(store).toBe(memoryOnlyStore);
    const queue = new AnswerQueue(store, ama);
    expect(queue.persistent).toBe(false);
    queue.add({ questionId: "q1", option: "A" });
    expect(await new AnswerQueue(store, ama).restore()).toEqual([]);
  });

  it("an IndexedDB that refuses to open turns persistence off instead of failing", async () => {
    const refusing = {
      open: () => {
        throw new DOMException("blocked", "SecurityError");
      },
    } as unknown as IDBFactory;
    const store = indexedDbStore(refusing);
    await store.put(ama, { questionId: "q1", option: "A" });
    expect(store.persistent).toBe(false);
    expect(await store.load(ama)).toEqual([]);
  });

  it("never sends one student's answers while another is signed in", async () => {
    const queue = new AnswerQueue(mapStore(), ama);
    queue.add({ questionId: "q1", option: "A" });
    const spy = vi.spyOn(studentTokens, "studentId").mockReturnValue("s2");
    const send = vi.fn(async () => ack(["q1"]));
    await expect(flushAnswers("r1", queue, send)).rejects.toMatchObject({ code: STUDENT_CHANGED });
    expect(send).not.toHaveBeenCalled();
    spy.mockReturnValue("s1");
    await flushAnswers("r1", queue, send);
    expect(send).toHaveBeenCalledOnce();
    spy.mockRestore();
    expect(new ApiError("x", 401, STUDENT_CHANGED).status).toBe(401);
  });
});
