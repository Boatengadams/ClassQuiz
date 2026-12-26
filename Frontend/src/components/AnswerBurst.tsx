import type { Celebration } from "../api/play";
import { WRONG_LINE } from "../api/play";

/**
 * The pop-up after an answer when the lecturer turned on right/wrong (F46): a burst of two emojis and a short line
 * for a correct answer, a calm line for a wrong one. F87: the right option itself is marked on the question, and a
 * streak of 3, 5 or 10 right in a row gets a flame badge. It is decoration: the question screen announces
 * "Correct" / "Not correct" in its own status region. CSS only (quiz-play.css).
 */
export default function AnswerBurst({
  kind,
  celebration,
  streak = null,
}: {
  kind: "correct" | "wrong";
  celebration: Celebration;
  streak?: number | null;
}) {
  return (
    <div className={`answer-burst is-${kind}`} aria-hidden="true">
      <div className="answer-burst__card">
        {kind === "correct" ? (
          <>
            <div className="answer-burst__emojis">
              <span>{celebration.emojis[0]}</span>
              <span>{celebration.emojis[1]}</span>
            </div>
            <strong>{celebration.line}</strong>
            {streak !== null && <span className="answer-burst__streak">🔥 {streak} in a row</span>}
          </>
        ) : (
          <strong>{WRONG_LINE}</strong>
        )}
      </div>
    </div>
  );
}
