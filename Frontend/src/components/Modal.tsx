import { useEffect, useId, useRef, type ReactNode } from "react";
import { focusableIn, nextFocusInTrap } from "./ui";

type ModalProps = {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  description?: ReactNode;
  children?: ReactNode;
  /** Buttons, shown at the end (stacked on phones, in a row from 640 px). */
  actions?: ReactNode;
  /** "dialog" is centred; "sheet" slides up from the bottom on phones. */
  variant?: "dialog" | "sheet";
  icon?: ReactNode;
};

/**
 * An accessible modal: role="dialog" + aria-modal, labelled by its title, Escape and the backdrop close it,
 * Tab stays inside, focus moves in on open and back to the opener on close.
 */
export default function Modal({
  open,
  onClose,
  title,
  description,
  children,
  actions,
  variant = "dialog",
  icon,
}: ModalProps) {
  const panel = useRef<HTMLDivElement>(null);
  const titleId = useId();
  const descriptionId = useId();
  const closeRef = useRef(onClose);
  closeRef.current = onClose;

  useEffect(() => {
    if (!open) return;
    const opener = document.activeElement as HTMLElement | null;
    const node = panel.current;
    (node && (focusableIn(node)[0] ?? node))?.focus();

    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        event.preventDefault();
        closeRef.current();
        return;
      }
      if (event.key === "Tab" && node) {
        const target = nextFocusInTrap(focusableIn(node), document.activeElement, event.shiftKey);
        if (target) {
          event.preventDefault();
          target.focus();
        }
      }
    }

    document.addEventListener("keydown", onKeyDown);
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", onKeyDown);
      document.body.style.overflow = overflow;
      opener?.focus?.();
    };
  }, [open]);

  if (!open) return null;
  const sheet = variant === "sheet";
  return (
    <div
      className={sheet ? "overlay sheet-overlay" : "overlay"}
      role="presentation"
      onMouseDown={onClose}
    >
      <div
        ref={panel}
        className={sheet ? "bottom-sheet" : "dialog"}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        aria-describedby={description ? descriptionId : undefined}
        tabIndex={-1}
        onMouseDown={(event) => event.stopPropagation()}
      >
        {sheet && <span className="sheet-handle" aria-hidden="true" />}
        {icon && (
          <div className="dialog-icon" aria-hidden="true">
            {icon}
          </div>
        )}
        <h2 id={titleId}>{title}</h2>
        {description && <p id={descriptionId}>{description}</p>}
        {children}
        {actions && <div className="dialog-actions">{actions}</div>}
      </div>
    </div>
  );
}
