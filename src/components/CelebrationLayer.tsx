import { useEffect, useRef, useState, type CSSProperties } from "react";

const cardSelector = [
  ".card",
  ".landing-hero",
  ".app-mark",
  ".lecturer-brand-mark",
  ".landing-join-card",
  ".student-quiz-library",
  ".student-history-card",
  ".quiz-table-row",
  ".question-list-item",
  ".lap-group",
  ".login-panel",
].join(",");

const emojis = ["🎉", "✨", "🏆", "⭐", "🎊", "🙌", "💫", "🥳"];

type Burst = {
  id: number;
  x: number;
  y: number;
};

export default function CelebrationLayer() {
  const [burst, setBurst] = useState<Burst | null>(null);
  const lastTap = useRef<{ time: number; card: Element | null }>({ time: 0, card: null });

  useEffect(() => {
    function celebrate(event: PointerEvent) {
      const target = event.target as HTMLElement;
      const logo = target.closest(".app-mark, .lecturer-brand-mark");
      if (!logo && target.closest("button, a, input, select, textarea, label")) return;
      const card = logo ?? target.closest(cardSelector);
      if (!card) return;

      const now = Date.now();
      const isDoubleTap = lastTap.current.card === card && now - lastTap.current.time < 340;
      lastTap.current = { time: now, card };
      if (!isDoubleTap) return;

      const bounds = card.getBoundingClientRect();
      setBurst({
        id: now,
        x: Math.min(Math.max(event.clientX || bounds.left + bounds.width / 2, 52), window.innerWidth - 52),
        y: Math.min(Math.max(event.clientY || bounds.top + bounds.height / 2, 90), window.innerHeight - 90),
      });
      window.setTimeout(() => setBurst((current) => current?.id === now ? null : current), 1900);
      lastTap.current = { time: 0, card: null };
    }

    document.addEventListener("pointerup", celebrate);
    return () => document.removeEventListener("pointerup", celebrate);
  }, []);

  if (!burst) return null;

  return (
    <div className="celebration-layer" aria-live="polite" aria-label="Hurray!">
      <div className="celebration-glow" style={{ left: burst.x, top: burst.y }} />
      <div className="celebration-message" style={{ left: burst.x, top: burst.y }}><span>Hurray!</span><small>Keep shining</small></div>
      {Array.from({ length: 28 }, (_, index) => {
        const angle = (index / 28) * Math.PI * 2;
        const distance = 92 + (index % 5) * 18;
        const style = {
          left: burst.x,
          top: burst.y,
          "--burst-x": `${Math.cos(angle) * distance}px`,
          "--burst-y": `${Math.sin(angle) * distance - 34}px`,
          "--burst-rotate": `${(index % 2 ? 1 : -1) * (90 + index * 13)}deg`,
          "--burst-delay": `${(index % 7) * 24}ms`,
        } as CSSProperties;
        return <span className="celebration-particle" style={style} key={`${burst.id}-${index}`}>{emojis[index % emojis.length]}</span>;
      })}
    </div>
  );
}
