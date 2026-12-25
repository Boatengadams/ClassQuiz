import { describe, expect, it } from "vitest";
import { indexedDbStore, memoryOnlyStore, type AnswerStore } from "./answerStore";
import { AnswerQueue, flushAnswers } from "./play";
import type { AnswerAck, AnswerItem } from "./types";

/** A store kept in a Map, standing in for IndexedDB (Vitest runs in Node, which has none). */
function mapStore(): AnswerStore & { rows: Map<string, AnswerItem> } {
  const rows = new Map<string, AnswerItem>();
  return {
    rows,
    persistent: true,
    put: async (runId, item) => {
      const key = `${runId}:${item.questionId}`;
      if (!rows.has(key)) rows.set(key, item);
    },
    remove: async (runId, ids) => {
      for (const id of ids) rows.delete(`${runId}:${id}`);
    },
    load: async (runId) =>
      [...rows.entries()].filter(([k]) => k.startsWith(`${runId}:`)).map(([, v]) => v),
    clearRun: async (runId) => {
      for (const k of [...rows.keys()]) if (k.startsWith(`${runId}:`)) rows.delete(k);
    },
    clearAll: async () => rows.clear(),
  };
}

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
    const queue = new AnswerQueue(store, "r1");
    queue.add({ questionId: "q1", option: "A", elapsedMs: 900 });
    queue.add({ questionId: "q2", option: null, elapsedMs: 30000 });
    expect(store.rows.size).toBe(2);
    await flushAnswers("r1", queue, async () => ack(["q1"]));
    await Promise.resolve();
    expect([...store.rows.keys()]).toEqual(["r1:q2"]);
  });

  it("a reload puts the unsent answers back first, and never twice", async () => {
    const store = mapStore();
    const before = new AnswerQueue(store, "r1");
    before.add({ questionId: "q1", option: "B" });
    before.add({ questionId: "q2", option: "C" });

    const after = new AnswerQueue(store, "r1");
    after.add({ questionId: "q3", option: "D" });
    expect(await after.restore()).toEqual(["q1", "q2"]);
    expect(after.ids()).toEqual(["q1", "q2", "q3"]);
    // restoring again adds nothing
    expect(await after.restore()).toEqual([]);
    expect(after.size).toBe(3);
  });

  it("keeps the first choice when a question is answered again after a reload", async () => {
    const store = mapStore();
    new AnswerQueue(store, "r1").add({ questionId: "q1", option: "A" });
    const after = new AnswerQueue(store, "r1");
    await after.restore();
    after.add({ questionId: "q1", option: "B" });
    expect(after.pending()).toEqual([{ questionId: "q1", option: "A" }]);
  });

  it("keeps runs apart and clears them", async () => {
    const store = mapStore();
    new AnswerQueue(store, "r1").add({ questionId: "q1", option: "A" });
    new AnswerQueue(store, "r2").add({ questionId: "q1", option: "B" });
    expect(await new AnswerQueue(store, "r2").restore()).toEqual(["q1"]);
    await store.clearRun("r1");
    expect(await store.load("r1")).toEqual([]);
    await store.clearAll();
    expect(store.rows.size).toBe(0);
  });

  it("without IndexedDB nothing is kept and the queue says so", async () => {
    const store = indexedDbStore(undefined);
    expect(store).toBe(memoryOnlyStore);
    const queue = new AnswerQueue(store, "r1");
    expect(queue.persistent).toBe(false);
    queue.add({ questionId: "q1", option: "A" });
    expect(await new AnswerQueue(store, "r1").restore()).toEqual([]);
  });

  it("an IndexedDB that refuses to open turns persistence off instead of failing", async () => {
    const refusing = {
      open: () => {
        throw new DOMException("blocked", "SecurityError");
      },
    } as unknown as IDBFactory;
    const store = indexedDbStore(refusing);
    await store.put("r1", { questionId: "q1", option: "A" });
    expect(store.persistent).toBe(false);
    expect(await store.load("r1")).toEqual([]);
  });
});
