import type { Celebration } from "../api/play";
import { WRONG_LINE } from "../api/play";

/**
 * The pop-up after an answer when the lecturer turned on right/wrong (F46): a burst of two emojis and a short line
 * for a correct answer, a calm line for a wrong one. It never shows the correct answer. It is decoration: the
 * question screen announces "Correct" / "Not correct" in its own status region. CSS only (quiz-play.css).
 */
export default function AnswerBurst({
  kind,
  celebration,
}: {
  kind: "correct" | "wrong";
  celebration: Celebration;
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
          </>
        ) : (
          <strong>{WRONG_LINE}</strong>
        )}
      </div>
    </div>
  );
}
