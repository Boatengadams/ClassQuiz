import { useEffect, useState } from "react";
import { Button, Icon } from "./Foundation";
import {
  dismissUpdate,
  getUpdateState,
  markUpdateWaiting,
  showsUpdateBar,
  subscribeUpdate,
} from "./update";

/** How often an open app asks the server whether a new version exists. */
const CHECK_EVERY_MS = 60 * 60 * 1000;

let registration: ServiceWorkerRegistration | null = null;

/** A new worker that installed while an older one controls the page is a waiting update. */
function watch(worker: ServiceWorker | null) {
  if (!worker) return;
  const check = () => {
    if (worker.state === "installed" && navigator.serviceWorker.controller) markUpdateWaiting();
  };
  check();
  worker.addEventListener("statechange", check);
}

/**
 * Registers the service worker (F50) and listens for a new version. Called once from main.tsx. The new version
 * still waits (no skipWaiting) until the user taps Reload in the bar.
 */
export function startUpdateChecks() {
  if (registration || !("serviceWorker" in navigator) || import.meta.env.DEV) return;
  const register = () =>
    navigator.serviceWorker
      .register("/sw.js", { scope: "/" })
      .then((reg) => {
        registration = reg;
        if (reg.waiting) watch(reg.waiting);
        reg.addEventListener("updatefound", () => watch(reg.installing));
        setInterval(() => {
          if (navigator.onLine) reg.update().catch(() => undefined);
        }, CHECK_EVERY_MS);
      })
      .catch(() => undefined);
  if (document.readyState === "complete") register();
  else window.addEventListener("load", register, { once: true });
}

/** Switches to the waiting version and reloads once it has taken over. */
function activateUpdate() {
  const waiting = registration?.waiting;
  if (!waiting) {
    window.location.reload();
    return;
  }
  let reloaded = false;
  navigator.serviceWorker.addEventListener("controllerchange", () => {
    if (reloaded) return;
    reloaded = true;
    window.location.reload();
  });
  waiting.postMessage({ type: "SKIP_WAITING" });
}

/** "A new version of ClassQuiz is ready." with Reload; hidden while a quiz lap is open or after Close. */
export default function UpdateBar() {
  const [state, setState] = useState(getUpdateState);
  const [reloading, setReloading] = useState(false);

  useEffect(() => subscribeUpdate(() => setState(getUpdateState())), []);

  if (!showsUpdateBar(state)) return null;

  return (
    <div className="update-bar" role="status">
      <Icon name="refresh" size={20} />
      <span>A new version of ClassQuiz is ready.</span>
      <Button
        size="sm"
        loading={reloading}
        onClick={() => {
          setReloading(true);
          activateUpdate();
        }}
      >
        Reload
      </Button>
      <Button
        variant="ghost"
        size="sm"
        aria-label="Close: update later"
        disabled={reloading}
        onClick={dismissUpdate}
      >
        <Icon name="close" size={18} />
      </Button>
    </div>
  );
}
