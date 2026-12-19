import { useEffect, useState } from "react";
import { Button } from "../components/Foundation";
import {
  pushErrorMessage,
  pushPublicKey,
  pushState,
  subscribePush,
  unsubscribePush,
  type PushRequester,
} from "../api/push";
import { clickAttr } from "../observability/analytics";

const ASKED = "classquiz-push-permission";

function installed(): boolean {
  return (
    window.matchMedia("(display-mode: standalone)").matches ||
    Boolean((navigator as Navigator & { standalone?: boolean }).standalone)
  );
}

export function PushPermissionCard({ requester }: { requester: PushRequester }) {
  const [visible, setVisible] = useState(false);
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (
      !installed() ||
      !("Notification" in window) ||
      localStorage.getItem(ASKED) ||
      Notification.permission !== "default"
    )
      return;
    let alive = true;
    void pushPublicKey()
      .then((key) => alive && key && setVisible(true))
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, []);

  if (!visible) return null;
  const dismiss = () => {
    localStorage.setItem(ASKED, "dismissed");
    setVisible(false);
  };
  return (
    <section
      aria-label="Notifications"
      style={{
        margin: "16px 0",
        padding: 16,
        borderRadius: 16,
        background: "var(--color-surface)",
      }}
    >
      <h2>Get notified</h2>
      <p>Get notified when check-in opens and when results are ready.</p>
      {problem && <p role="alert">{problem}</p>}
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        <Button
          {...clickAttr("push.allow")}
          loading={busy}
          onClick={() => {
            setBusy(true);
            void subscribePush(requester)
              .then(dismiss)
              .catch((error: unknown) =>
                setProblem(
                  pushErrorMessage(
                    error instanceof Error ? (error as { code?: string }).code : undefined,
                  ),
                ),
              )
              .finally(() => setBusy(false));
          }}
        >
          Allow
        </Button>
        <Button variant="ghost" onClick={dismiss}>
          Not now
        </Button>
      </div>
    </section>
  );
}

export function PushSettings({ requester }: { requester: PushRequester }) {
  const [state, setState] = useState<Awaited<ReturnType<typeof pushState>>>("unsupported");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");
  const refresh = () =>
    void pushState()
      .then(setState)
      .catch(() => setState("unsupported"));
  useEffect(refresh, []);
  const mode = navigator.userAgent;
  const iphoneBrowser = /iPhone|iPad|iPod/i.test(mode) && !installed();

  async function change(on: boolean) {
    setProblem("");
    setBusy(true);
    try {
      if (on) await subscribePush(requester);
      else await unsubscribePush(requester);
      refresh();
    } catch (error) {
      const code =
        typeof error === "object" && error !== null && "code" in error
          ? String(error.code)
          : undefined;
      setProblem(pushErrorMessage(code));
      refresh();
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      {iphoneBrowser ? (
        <p>Install ClassQuiz to your home screen to get notifications.</p>
      ) : (
        <label className="toggle-row profile-setting">
          <span>
            Notifications
            <span className="profile-setting__hint">
              {state === "denied"
                ? "Allow notifications in your browser settings."
                : state === "not-configured"
                  ? "Not available right now."
                  : "Check-in and quiz updates for your courses."}
            </span>
          </span>
          <input
            type="checkbox"
            role="switch"
            checked={state === "on"}
            disabled={
              busy || state === "unsupported" || state === "not-configured" || state === "denied"
            }
            onChange={(event) => void change(event.currentTarget.checked)}
          />
          <span className="toggle-track" aria-hidden="true">
            <span />
          </span>
        </label>
      )}
      {problem && <p role="alert">{problem}</p>}
    </div>
  );
}
