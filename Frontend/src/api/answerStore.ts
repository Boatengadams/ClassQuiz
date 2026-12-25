import type { AnswerItem } from "./types";

/**
 * F82: where unsent quiz answers wait, so a reload, a closed tab or the phone closing the app doesn't lose them.
 * One record per answer, keyed by the signed-in student, the run and the question, and removed as soon as the server
 * acknowledges it. Records belong to one student: a quiz only ever loads its own student's, and every other student's
 * are deleted before it starts, so on a shared phone nobody can send someone else's answers. IndexedDB only (never
 * localStorage). When IndexedDB is missing or refuses, every call quietly does nothing and `persistent` says so, so
 * the screen doesn't promise storage it doesn't have.
 */
export interface AnswerStore {
  /** False when answers can't be kept (no IndexedDB, or it refused); known for sure after the first call. */
  readonly persistent: boolean;
  put(owner: Owner, item: AnswerItem): Promise<void>;
  remove(owner: Owner, questionIds: readonly string[]): Promise<void>;
  load(owner: Owner): Promise<AnswerItem[]>;
  /** Deletes every record that isn't this student's. */
  keepOnly(studentId: string): Promise<void>;
  clearRun(owner: Owner): Promise<void>;
  clearAll(): Promise<void>;
}

/** Whose answers, in which run. */
export type Owner = { studentId: string; runId: string };

type Row = { key: string; owner: string; studentId: string; at: number; item: AnswerItem };

const DB_NAME = "classquiz-answers";
const DB_VERSION = 2;
const STORE = "answers";

const ownerKey = (o: Owner) => `${o.studentId}:${o.runId}`;
const keyOf = (o: Owner, questionId: string) => `${ownerKey(o)}:${questionId}`;

/** A store that keeps nothing: used where IndexedDB isn't available, without a signed-in student, and in tests. */
export const memoryOnlyStore: AnswerStore = {
  persistent: false,
  put: async () => {},
  remove: async () => {},
  load: async () => [],
  keepOnly: async () => {},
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
    const req = factory.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      // version 1 rows had no student: drop them rather than guess whose they were
      if (req.result.objectStoreNames.contains(STORE)) req.result.deleteObjectStore(STORE);
      const store = req.result.createObjectStore(STORE, { keyPath: "key" });
      store.createIndex("owner", "owner");
    };
    // another tab still holds the old version open: work without storage rather than wait for it
    const blocked = new Promise<null>((resolve) => {
      req.onblocked = () => resolve(null);
    });
    const handle = await Promise.race([request(req), blocked]);
    // a newer version opening in another tab never waits on this one
    if (handle) handle.onversionchange = () => handle.close();
    return handle;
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
  ): Promise<T> {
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

  return {
    get persistent() {
      return usable;
    },
    put: (owner, item) =>
      run(
        "readwrite",
        async (store) => {
          const row: Row = {
            key: keyOf(owner, item.questionId),
            owner: ownerKey(owner),
            studentId: owner.studentId,
            at: Date.now(),
            item,
          };
          // an answer is stored once: a repeat of the same question keeps the first
          const existing = await request(store.get(row.key));
          if (!existing) await request(store.put(row));
        },
        undefined,
      ),
    remove: (owner, questionIds) =>
      run(
        "readwrite",
        async (store) => {
          for (const id of questionIds) await request(store.delete(keyOf(owner, id)));
        },
        undefined,
      ),
    load: (owner) =>
      run(
        "readonly",
        async (store) => {
          const rows = (await request(store.index("owner").getAll(ownerKey(owner)))) as Row[];
          return rows
            .filter((row) => row.studentId === owner.studentId)
            .sort((a, b) => a.at - b.at)
            .map((row) => row.item);
        },
        [] as AnswerItem[],
      ),
    keepOnly: (studentId) =>
      run(
        "readwrite",
        async (store) => {
          const rows = (await request(store.getAll())) as Row[];
          for (const row of rows) {
            if (row.studentId !== studentId) await request(store.delete(row.key));
          }
        },
        undefined,
      ),
    clearRun: (owner) =>
      run(
        "readwrite",
        async (store) => {
          const keys = await request(store.index("owner").getAllKeys(ownerKey(owner)));
          for (const key of keys) await request(store.delete(key));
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
