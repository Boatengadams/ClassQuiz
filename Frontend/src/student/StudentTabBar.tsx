import { useEffect } from "react";
import { Icon, type IconName } from "../components/Foundation";
import { clickAttr } from "../observability/analytics";

export type StudentTab = "join" | "quizzes" | "profile";

const TABS: { id: StudentTab; label: string; icon: IconName }[] = [
  { id: "join", label: "Join", icon: "play" },
  { id: "quizzes", label: "My quizzes", icon: "quiz" },
  { id: "profile", label: "Profile", icon: "user" },
];

/**
 * The signed-in student's floating glass bar (F32). The highlight slides to the active tab (transform only).
 * While it is shown, `body.with-tabbar` lifts the sticky action button and toasts above it.
 */
export default function StudentTabBar({
  active,
  onSelect,
}: {
  active: StudentTab;
  onSelect: (tab: StudentTab) => void;
}) {
  useEffect(() => {
    document.body.classList.add("with-tabbar");
    return () => document.body.classList.remove("with-tabbar");
  }, []);
  const index = Math.max(
    0,
    TABS.findIndex((t) => t.id === active),
  );
  return (
    <nav className="student-tabbar" aria-label="Student menu">
      <span
        className="student-tabbar__highlight"
        aria-hidden="true"
        style={{ transform: `translateX(${index * 100}%)` }}
      />
      {TABS.map((tab) => (
        <button
          key={tab.id}
          type="button"
          className={tab.id === active ? "is-active" : ""}
          aria-current={tab.id === active ? "page" : undefined}
          onClick={() => onSelect(tab.id)}
          {...clickAttr(`tab.${tab.id}`)}
        >
          <Icon name={tab.icon} size={22} />
          <span>{tab.label}</span>
        </button>
      ))}
    </nav>
  );
}
