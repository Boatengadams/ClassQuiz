import type { AnswerItem } from "./types";

/**
 * F82: where unsent quiz answers wait, so a reload, a closed tab or the phone closing the app doesn't lose them.
 * One record per answer, keyed by run and question; removed as soon as the server acknowledges it. IndexedDB only
 * (never localStorage). When IndexedDB is missing or refuses, every call quietly does nothing and `persistent`
 * says so, so the screen doesn't promise storage it doesn't have.
 */
export interface AnswerStore {
  /** False when answers can't be kept (no IndexedDB, or it refused); known for sure after the first call. */
  readonly persistent: boolean;
  put(runId: string, item: AnswerItem): Promise<void>;
  remove(runId: string, questionIds: readonly string[]): Promise<void>;
  load(runId: string): Promise<AnswerItem[]>;
  clearRun(runId: string): Promise<void>;
  clearAll(): Promise<void>;
}

type Row = { key: string; runId: string; at: number; item: AnswerItem };

const DB_NAME = "classquiz-answers";
const STORE = "answers";

const keyOf = (runId: string, questionId: string) => `${runId}:${questionId}`;

/** A store that keeps nothing: used where IndexedDB isn't available, and in tests. */
export const memoryOnlyStore: AnswerStore = {
  persistent: false,
  put: async () => {},
  remove: async () => {},
  load: async () => [],
  clearRun: async () => {},
  clearAll: async () => {},
};

function request<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

function done(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
    tx.onabort = () => reject(tx.error);
  });
}

/** Opens the answers database, or null when the browser has no IndexedDB or refuses it (private modes). */
async function open(factory: IDBFactory): Promise<IDBDatabase | null> {
  try {
    const req = factory.open(DB_NAME, 1);
    req.onupgradeneeded = () => {
      const store = req.result.createObjectStore(STORE, { keyPath: "key" });
      store.createIndex("runId", "runId");
    };
    return await request(req);
  } catch {
    return null;
  }
}

export function indexedDbStore(
  factory: IDBFactory | undefined = globalThis.indexedDB,
): AnswerStore {
  if (!factory) return memoryOnlyStore;
  let db: Promise<IDBDatabase | null> | null = null;
  let usable = true;
  const database = () =>
    (db ??= open(factory).then((handle) => {
      usable = handle !== null;
      return handle;
    }));

  /** Runs one transaction; any failure is swallowed, because the in-memory queue still sends the answers. */
  async function run<T>(
    mode: IDBTransactionMode,
    work: (store: IDBObjectStore) => Promise<T>,
    fallback: T,
  ) {
    try {
      const handle = await database();
      if (!handle) return fallback;
      const tx = handle.transaction(STORE, mode);
      const result = await work(tx.objectStore(STORE));
      await done(tx);
      return result;
    } catch {
      return fallback;
    }
  }

  async function runIds(store: IDBObjectStore, runId: string): Promise<IDBValidKey[]> {
    return request(store.index("runId").getAllKeys(runId));
  }

  return {
    get persistent() {
      return usable;
    },
    put: (runId, item) =>
      run(
        "readwrite",
        async (store) => {
          const row: Row = { key: keyOf(runId, item.questionId), runId, at: Date.now(), item };
          // an answer is stored once: a repeat of the same question keeps the first
          const existing = await request(store.get(row.key));
          if (!existing) await request(store.put(row));
        },
        undefined,
      ),
    remove: (runId, questionIds) =>
      run(
        "readwrite",
        async (store) => {
          for (const id of questionIds) await request(store.delete(keyOf(runId, id)));
        },
        undefined,
      ),
    load: (runId) =>
      run(
        "readonly",
        async (store) => {
          const rows = (await request(store.index("runId").getAll(runId))) as Row[];
          return rows.sort((a, b) => a.at - b.at).map((row) => row.item);
        },
        [] as AnswerItem[],
      ),
    clearRun: (runId) =>
      run(
        "readwrite",
        async (store) => {
          for (const key of await runIds(store, runId)) await request(store.delete(key));
        },
        undefined,
      ),
    clearAll: () =>
      run(
        "readwrite",
        async (store) => {
          await request(store.clear());
        },
        undefined,
      ),
  };
}

let shared: AnswerStore | null = null;

/** The app's one answer store. */
export function answerStore(): AnswerStore {
  return (shared ??= indexedDbStore());
}
