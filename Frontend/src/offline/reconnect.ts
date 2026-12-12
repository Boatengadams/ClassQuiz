import { useEffect } from "preact/hooks";

export function watchReconnect(
  win: EventTarget,
  doc: EventTarget & { visibilityState: string },
  flush: () => void,
): () => void {
  const onOnline = () => flush();
  const onVisibilityChange = () => {
    if (doc.visibilityState === "visible") flush();
  };

  win.addEventListener("online", onOnline);
  doc.addEventListener("visibilitychange", onVisibilityChange);

  return () => {
    win.removeEventListener("online", onOnline);
    doc.removeEventListener("visibilitychange", onVisibilityChange);
  };
}

export function useResendOnReconnect(flush: () => void): void {
  useEffect(() => watchReconnect(window, document, flush), [flush]);
}
