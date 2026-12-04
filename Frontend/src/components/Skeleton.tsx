import type { CSSProperties } from "react";

type SkeletonProps = {
  /** "text" is a 14 px line; "circle" a round avatar; "block" any box. */
  variant?: "text" | "circle" | "block";
  width?: CSSProperties["width"];
  height?: CSSProperties["height"];
};

/**
 * A placeholder shaped like the content to come. It stays still (no shimmer): put aria-busy="true" on the
 * region that is loading, or use SkeletonList, which also names the wait for screen readers.
 */
export function Skeleton({ variant = "text", width, height }: SkeletonProps) {
  const size = variant === "circle" ? (width ?? 40) : width;
  return (
    <span
      className={`skeleton skeleton--${variant}`}
      style={{ width: size ?? "100%", height: variant === "circle" ? size : height }}
      aria-hidden="true"
    />
  );
}

/** Rows of avatar + two lines, for lists that are loading. */
export function SkeletonList({ rows = 3, label = "Loading" }: { rows?: number; label?: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={label} className="skeleton-list">
      {Array.from({ length: rows }, (_, index) => (
        <div key={index} className="list-row">
          <Skeleton variant="circle" width={40} />
          <span style={{ flex: 1, display: "grid", gap: "var(--space-2)" }}>
            <Skeleton width="60%" />
            <Skeleton width="35%" />
          </span>
        </div>
      ))}
    </div>
  );
}

export default Skeleton;
