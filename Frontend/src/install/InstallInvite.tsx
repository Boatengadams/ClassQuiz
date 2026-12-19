import { useEffect, useState } from "react";
import { Button } from "../components/Foundation";
import { installMode } from "./platform";
import { hasInstallPrompt, showInstallPrompt } from "./prompt";
import { clickAttr } from "../observability/analytics";

const DISMISSED = "classquiz-install-invite";

function currentMode() {
  return installMode({
    userAgent: navigator.userAgent,
    maxTouchPoints: navigator.maxTouchPoints,
    standalone:
      window.matchMedia("(display-mode: standalone)").matches ||
      ("standalone" in navigator &&
        Boolean((navigator as Navigator & { standalone?: boolean }).standalone)),
    hasPromptEvent: hasInstallPrompt(),
  });
}

/** Whether the one-time invite has anything to show on this device (not installed, a known way to install, not
 * dismissed). The passkey step uses it to skip its extra screen when there is nothing to offer. */
export function canShowInstallInvite(): boolean {
  const mode = currentMode();
  return mode !== "installed" && mode !== "unsupported" && localStorage.getItem(DISMISSED) !== "dismissed";
}

export default function InstallInvite({ always = false }: { always?: boolean }) {
  const [mode, setMode] = useState(currentMode);
  const [dismissed, setDismissed] = useState(() => localStorage.getItem(DISMISSED) === "dismissed");

  useEffect(() => {
    const update = () => setMode(currentMode());
    window.addEventListener("classquiz-install-prompt", update);
    window.addEventListener("appinstalled", update);
    return () => {
      window.removeEventListener("classquiz-install-prompt", update);
      window.removeEventListener("appinstalled", update);
    };
  }, []);

  if (mode === "installed" || mode === "unsupported" || (!always && dismissed)) return null;
  const promptMode = mode === "prompt";
  const title = promptMode ? "Install ClassQuiz" : "Add ClassQuiz to your home screen";
  return (
    <section
      aria-label="Install ClassQuiz"
      style={{
        margin: "16px 0",
        padding: 16,
        borderRadius: 16,
        background: "var(--color-surface)",
      }}
    >
      <h2 style={{ margin: "0 0 8px", fontSize: 18 }}>{title}</h2>
      <p style={{ margin: "0 0 12px", color: "var(--color-text-muted)" }}>
        {promptMode && "Install ClassQuiz for quick access."}
        {mode === "ios" && "Tap Share, then Add to Home Screen."}
        {mode === "safari-mac" && "Choose File → Add to Dock."}
        {mode === "firefox" && "To install, open ClassQuiz in Chrome or Edge."}
      </p>
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        {promptMode && (
          <Button onClick={() => void showInstallPrompt()} {...clickAttr("install.open")}>
            Install ClassQuiz
          </Button>
        )}
        {!always && (
          <Button
            variant="ghost"
            onClick={() => {
              localStorage.setItem(DISMISSED, "dismissed");
              setDismissed(true);
            }}
          >
            Not now
          </Button>
        )}
      </div>
    </section>
  );
}
