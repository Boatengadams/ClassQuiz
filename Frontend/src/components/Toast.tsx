import { useEffect, useState, type ReactNode } from "react";
import { Icon } from "./Foundation";
import { dismissToast, getToasts, subscribeToasts } from "./toast";
import { toastRole, type ToastTone } from "./ui";

/** Holds toasts at the bottom (bottom-right from 640 px). Put one near the root of a screen. */
export function ToastRegion({ children }: { children?: ReactNode }) {
  return <div className="toast-region">{children}</div>;
}

type ToastItemProps = {
  title: ReactNode;
  description?: ReactNode;
  tone?: ToastTone;
  onClose?: () => void;
};

/** One message. Errors are announced at once (role="alert"); others politely (role="status"). */
export function ToastItem({ title, description, tone = "success", onClose }: ToastItemProps) {
  return (
    <div className={`toast toast--${tone}`} role={toastRole(tone)}>
      <span className="toast-check" aria-hidden="true">
        <Icon name={tone === "error" ? "warning" : tone === "info" ? "info" : "check"} size={18} />
      </span>
      <span>
        <strong>{title}</strong>
        {description && <small>{description}</small>}
      </span>
      {onClose && (
        <button type="button" aria-label="Dismiss" onClick={onClose}>
          <Icon name="close" size={20} />
        </button>
      )}
    </div>
  );
}

/** The app-wide toasts from `showToast()` (F31). Mounted once, in main.tsx. */
export function ToastHost() {
  const [toasts, setToasts] = useState(getToasts);
  useEffect(() => subscribeToasts(() => setToasts(getToasts())), []);
  if (toasts.length === 0) return null;
  return (
    <ToastRegion>
      {toasts.map((t) => (
        <ToastItem
          key={t.id}
          title={t.title}
          description={t.description}
          tone={t.tone}
          onClose={() => dismissToast(t.id)}
        />
      ))}
    </ToastRegion>
  );
}
