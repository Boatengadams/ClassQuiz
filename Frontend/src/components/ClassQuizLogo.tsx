import classQuizMark from "../assets/class-quiz-mark.webp";

/**
 * The ClassQuiz mark (128 px lossless WebP, shown at up to ~44 px). Decorative by default, because the name
 * "Class Quiz" is shown next to it almost everywhere; pass `alt` where the mark stands alone.
 */
export default function ClassQuizLogo({ alt = "" }: { alt?: string }) {
  return (
    <img
      className="class-quiz-logo"
      src={classQuizMark}
      alt={alt}
      width={128}
      height={128}
      decoding="async"
    />
  );
}
